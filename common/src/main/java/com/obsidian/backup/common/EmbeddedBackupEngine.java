package com.obsidian.backup.common;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.obsidian.backup.common.engine.ChunkEngine;
import com.obsidian.backup.common.engine.ObjectStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** In-process backup engine shared by Minecraft loaders and the standalone CLI. */
public class EmbeddedBackupEngine {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final List<String> EXCLUDES = List.of(
        "session.lock", "logs", "cache", "libraries", ".obsidian", ".git"
    );

    private final Path serverRoot;
    private final Path storageRoot;
    private final List<String> excludes;
    private final Path snapshotDir;
    private final ChunkEngine chunkEngine;
    private final ObjectStore objectStore;
    private final SnapshotSigner signer;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public EmbeddedBackupEngine(Path serverRoot) throws IOException {
        this(serverRoot, true);
    }

    /** @param enableSigning if true, snapshot manifests are Ed25519-signed. */
    public EmbeddedBackupEngine(Path serverRoot, boolean enableSigning) throws IOException {
        this(serverRoot, serverRoot, List.of(), enableSigning ? signingKey(serverRoot) : null);
    }

    private static SnapshotSigner signingKey(Path root) throws IOException {
        try (var ignored = new RepositoryLock(root)) {
            return SnapshotSigner.loadOrCreate(root);
        }
    }

    public static EmbeddedBackupEngine open(Path serverRoot, ObsidianConfig config) {
        try {
            Path root = serverRoot.toRealPath();
            Path storage = Files.createDirectories(root.resolve(config.storageRoot())).toRealPath();
            return new EmbeddedBackupEngine(root, storage, config.excludes(), signingKey(storage));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("Cannot open Obsidian backup repository", e);
        }
    }

    static EmbeddedBackupEngine reader(Path root) throws IOException {
        if (!Files.isDirectory(root.resolve(".obsidian/objects")) ||
            !Files.isDirectory(root.resolve(".obsidian/snapshots"))) {
            throw new IOException("Missing backup repository: " + root);
        }
        byte[] pub = Files.readAllBytes(root.resolve(".obsidian/keys/sign.pub"));
        return new EmbeddedBackupEngine(root, root, List.of(), SnapshotSigner.verifier(pub));
    }

    private EmbeddedBackupEngine(Path serverRoot, Path storageRoot, List<String> excludes,
                                 SnapshotSigner signer) throws IOException {
        this.serverRoot = serverRoot.toRealPath();
        this.storageRoot = storageRoot.toRealPath();
        this.snapshotDir = this.storageRoot.resolve(".obsidian/snapshots");
        this.excludes = new ArrayList<>(EXCLUDES);
        this.excludes.addAll(excludes);
        this.chunkEngine = new ChunkEngine();
        this.objectStore = new ObjectStore(storageRoot);
        this.signer = signer;
        Files.createDirectories(snapshotDir);
    }

    // ---- data model ----

    public static final class Manifest {
        public String id;
        public String timestamp;
        public String tag;
        public boolean automatic;
        public long fileCount;
        public long bytes;
        public long chunksTotal;
        public long chunksDeduped;
        public Map<String, List<String>> files = new LinkedHashMap<>();

        Set<String> hashes() {
            Set<String> result = new LinkedHashSet<>();
            files.values().forEach(result::addAll);
            return result;
        }
    }

    public static final class BackupResult {
        public final String snapshotId;
        public final int filesScanned;
        public final long chunksTotal;
        public final long chunksDeduped;
        public final long bytesProcessed;
        public BackupResult(String id, int files, long total, long deduped, long bytes) {
            this.snapshotId = id; this.filesScanned = files; this.chunksTotal = total;
            this.chunksDeduped = deduped; this.bytesProcessed = bytes;
        }
    }

    public static final class VerifyResult {
        public final int checked, healthy, corrupted;
        public VerifyResult(int c, int h, int x) { checked = c; healthy = h; corrupted = x; }
    }

    public static final class DiffResult {
        public final List<String> added = new ArrayList<>();
        public final List<String> modified = new ArrayList<>();
        public final List<String> deleted = new ArrayList<>();
    }

    public static final class TopFile {
        public final String path;
        public final long size;
        public TopFile(String p, long s) { path = p; size = s; }
    }

    // ---- backup ----

    public BackupResult backup(String tag, boolean incremental) throws IOException {
        // Both variants have complete manifests. CAS sharing is always safe, even for --full.
        return runBackup(tag, false);
    }

    BackupResult automaticBackup() throws IOException {
        return runBackup("auto", true);
    }

    private BackupResult runBackup(String tag, boolean automatic) throws IOException {
        if (!running.compareAndSet(false, true)) throw new IllegalStateException("Backup already running");
        cancelled.set(false);
        try (var ignored = new RepositoryLock(storageRoot)) {
            Manifest m = new Manifest();
            long millis = System.currentTimeMillis();
            while (Files.exists(snapshotDir.resolve("snap_" + millis + ".json"))) millis++;
            m.id = "snap_" + millis;
            m.timestamp = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
            m.tag = tag == null ? "" : tag;
            m.automatic = automatic;
            Set<String> checked = new HashSet<>();
            var buffer = chunkEngine.newBuffer();
            Files.walkFileTree(serverRoot, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    checkCancelled();
                    if (!dir.equals(serverRoot) && isExcluded(rel(dir))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    checkCancelled();
                    if (!attrs.isRegularFile() || isExcluded(rel(file))) return FileVisitResult.CONTINUE;
                    String path = rel(file);
                    checkPath(path);
                    List<String> hashes = new ArrayList<>();
                    try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                        chunkEngine.chunkStream(in, buffer, chunk -> {
                            checkCancelled();
                            m.bytes += chunk.size;
                            m.chunksTotal++;
                            hashes.add(chunk.hash);
                            if (!checked.add(chunk.hash) || objectStore.healthy(chunk.hash)) m.chunksDeduped++;
                            else objectStore.put(chunk.hash, chunk.data);
                        });
                    }
                    m.files.put(path, hashes);
                    m.fileCount++;
                    return FileVisitResult.CONTINUE;
                }
            });
            checkCancelled();
            if (m.files.isEmpty()) throw new IOException("No files to back up");
            byte[] bytes = GSON.toJson(m).getBytes(StandardCharsets.UTF_8);
            String signature = signer == null ? null : signer.sign(bytes);
            checkCancelled();
            publish(m.id, bytes, signature);
            return new BackupResult(m.id, (int) m.fileCount, m.chunksTotal, m.chunksDeduped, m.bytes);
        } finally {
            running.set(false);
        }
    }

    private void checkCancelled() throws IOException {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new IOException("Backup cancelled");
    }

    // ---- restore ----

    public void restore(String snapshotId) throws IOException {
        extract(snapshotId, serverRoot, null, true);
    }

    /** Stage a restore outside live files. Never merge into an existing directory. */
    public Path restoreTo(String id, Path destination, String file) throws IOException {
        Path target = destination.toAbsolutePath().normalize();
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Destination exists: " + target);
        Files.createDirectories(target.getParent());
        Path staging = Files.createTempDirectory(target.getParent(), ".restoring-");
        try {
            extract(id, staging, file, false);
            return Files.move(staging, target);
        } catch (IOException e) {
            throw new IOException("Incomplete restore in " + staging + ": " + e.getMessage(), e);
        }
    }

    public Path stageRestore(String id, String file) throws IOException {
        checkId(id);
        return restoreTo(id, storageRoot.resolve(".obsidian/restores").resolve(id + "-" + System.currentTimeMillis()), file);
    }

    private void extract(String id, Path base, String file, boolean overwrite) throws IOException {
        Manifest m = loadManifest(id);
        if (file != null && !m.files.containsKey(file)) throw new IOException("Unknown file: " + file);
        for (var entry : m.files.entrySet()) {
            if (file != null && !entry.getKey().equals(file)) continue;
            Path target = base.resolve(entry.getKey());
            for (Path p = target; !p.equals(base); p = p.getParent()) {
                if (Files.isSymbolicLink(p)) throw new IOException("Symlink in restore path: " + p);
            }
            Files.createDirectories(target.getParent());
            Path tmp = Files.createTempFile(target.getParent(), ".extract-", ".tmp");
            try {
                try (var out = Files.newOutputStream(tmp)) {
                    for (String hash : entry.getValue()) out.write(objectStore.get(hash));
                }
                if (overwrite) Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                else Files.move(tmp, target);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }

    // ---- verify ----

    public VerifyResult verify() throws IOException {
        Set<String> hashes = new HashSet<>();
        for (String id : snapshotIds()) hashes.addAll(loadManifest(id).hashes());
        int checked = 0, healthy = 0, corrupted = 0;
        for (String hash : hashes) {
            checked++;
            if (objectStore.healthy(hash)) healthy++;
            else corrupted++;
        }
        return new VerifyResult(checked, healthy, corrupted);
    }

    // ---- diff ----

    public DiffResult diff(String idA, String idB) throws IOException {
        Manifest a = loadManifest(idA), b = loadManifest(idB);
        DiffResult r = new DiffResult();
        for (String f : b.files.keySet()) {
            if (!a.files.containsKey(f)) r.added.add(f);
            else if (!a.files.get(f).equals(b.files.get(f))) r.modified.add(f);
        }
        for (String f : a.files.keySet()) {
            if (!b.files.containsKey(f)) r.deleted.add(f);
        }
        return r;
    }

    // ---- browse / top ----

    public List<String> browse(String snapshotId, String prefix) throws IOException {
        Manifest m = loadManifest(snapshotId);
        List<String> r = new ArrayList<>();
        for (String f : m.files.keySet()) {
            if (prefix == null || f.startsWith(prefix)) r.add(f);
        }
        return r;
    }

    public List<TopFile> top(int limit) throws IOException {
        Manifest latest = loadLatestManifest();
        if (latest == null) return Collections.emptyList();
        List<TopFile> r = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : latest.files.entrySet()) {
            long size = 0;
            for (String h : e.getValue()) {
                try { size += objectStore.size(h); } catch (IOException ignored) {}
            }
            r.add(new TopFile(e.getKey(), size));
        }
        r.sort((x, y) -> Long.compare(y.size, x.size));
        return r.size() > limit ? r.subList(0, limit) : r;
    }

    // ---- pin / clone / rollback / forecast / prune ----

    public void pin(String snapshotId, int days) throws IOException {
        try (var ignored = new RepositoryLock(storageRoot)) {
            loadManifest(snapshotId);
            if (days <= 0) throw new IOException("Pin duration must be positive");
            String content = "days=" + days + "\nat=" + System.currentTimeMillis() + "\n";
            ObjectStore.atomicWrite(snapshotDir.resolve(snapshotId + ".pin"), content.getBytes(StandardCharsets.UTF_8));
        }
    }

    public void clone(String snapshotId, String newName) throws IOException {
        if (newName.isEmpty() || newName.contains("..") || newName.contains("/") || newName.contains("\\")) {
            throw new IOException("Invalid world name: " + newName);
        }
        checkPath(newName);
        restoreTo(snapshotId, serverRoot.resolve(newName), null);
    }

    public void rollback(String snapshotId) throws IOException {
        restore(snapshotId);
    }

    public List<Manifest> listSnapshots() throws IOException {
        List<Manifest> result = new ArrayList<>();
        for (String id : snapshotIds()) result.add(loadManifest(id));
        return result;
    }

    public int prune(int keep) throws IOException {
        return prune(keep, false);
    }

    int prune(int keep, boolean automaticOnly) throws IOException {
        if (keep < 1) throw new IllegalArgumentException("Keep at least one snapshot");
        try (var ignored = new RepositoryLock(storageRoot)) {
            Set<String> live = new HashSet<>();
            List<String> discard = new ArrayList<>();
            // Fail closed: unreadable manifests must never lead to deleting referenced objects.
            List<String> ids = snapshotIds();
            if (ids.isEmpty()) return 0;
            int retained = 0;
            for (String id : ids) {
                Manifest m = loadManifest(id);
                if (!automaticOnly || m.automatic) {
                    if (retained >= keep && !pinned(id)) {
                        discard.add(id);
                        continue;
                    }
                    retained++;
                }
                live.addAll(m.hashes());
            }
            for (String id : discard) {
                Files.delete(snapshotDir.resolve(id + ".json"));
                Files.deleteIfExists(snapshotDir.resolve(id + ".sig"));
                Files.deleteIfExists(snapshotDir.resolve(id + ".pin"));
            }
            objectStore.gc(live);
            return discard.size();
        }
    }

    private boolean pinned(String id) throws IOException {
        Path path = snapshotDir.resolve(id + ".pin");
        if (!Files.exists(path)) return false;
        Properties pin = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            pin.load(reader);
        }
        Instant start = Instant.ofEpochMilli(Long.parseLong(pin.getProperty("at")));
        return start.plus(Integer.parseInt(pin.getProperty("days")), ChronoUnit.DAYS).isAfter(Instant.now());
    }

    public void exportSnapshot(String snapshotId, Path out) throws IOException {
        Manifest m = loadManifest(snapshotId);
        // Serialize manifest + referenced chunks into a single archive directory.
        Files.createDirectories(out);
        Files.write(out.resolve("manifest.json"), GSON.toJson(m).getBytes());
        Path chunksDir = out.resolve("objects");
        Files.createDirectories(chunksDir);
        for (List<String> hashes : m.files.values()) {
            for (String h : hashes) {
                if (!Files.exists(chunksDir.resolve(h))) {
                    Files.write(chunksDir.resolve(h), objectStore.get(h), StandardOpenOption.CREATE_NEW);
                }
            }
        }
    }

    public void cancel() {
        cancelled.set(true);
    }

    public boolean isRunning() { return running.get(); }

    /** Rough storage forecast: growth rate from the last two snapshots. */
    public String forecast() throws IOException {
        List<Manifest> snaps = listSnapshots();
        if (snaps.size() < 2) return "需要至少 2 个快照才能预测";
        Manifest last = snaps.get(0), prev = snaps.get(1);
        long sizeDiff = last.bytes - prev.bytes;
        long timeDiffMs;
        try {
            var fmt = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'");
            timeDiffMs = fmt.parse(last.timestamp).getTime() - fmt.parse(prev.timestamp).getTime();
        } catch (Exception e) {
            return "无法解析快照时间";
        }
        if (timeDiffMs <= 0) return "快照时间异常";
        double mbPerDay = (sizeDiff / 1024.0 / 1024.0) / (timeDiffMs / 86400000.0);
        return String.format("增长率: %.1f MB/天 (上次备份 %d MB)",
            mbPerDay, sizeDiff / 1024 / 1024);
    }

    // ---- internals ----

    private String rel(Path p) { return serverRoot.relativize(p).toString().replace('\\', '/'); }

    private boolean isExcluded(String rel) {
        if (rel.endsWith("/session.lock") || rel.endsWith("/.obsidian")) return true;
        for (String e : excludes) {
            if (rel.equals(e) || rel.startsWith(e + "/")) return true;
        }
        return false;
    }

    private Manifest loadLatestManifest() throws IOException {
        List<String> ids = snapshotIds();
        return ids.isEmpty() ? null : loadManifest(ids.get(0));
    }

    static void checkId(String id) throws IOException {
        if (id == null || !id.matches("snap_[0-9]{13}")) throw new IOException("Invalid snapshot ID");
    }

    private static void checkPath(String path) throws IOException {
        if (path == null || path.isEmpty() || path.contains("\\") || path.contains(":") || path.contains("\0")) {
            throw new IOException("Unsafe path: " + path);
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.equalsIgnoreCase(".obsidian")) {
                throw new IOException("Unsafe path: " + path);
            }
        }
    }

    public String recentSnapshots() throws IOException {
        var ids = snapshotIds();
        if (ids.isEmpty()) return "暂无快照";
        StringBuilder text = new StringBuilder("最近快照");
        for (String id : ids.subList(0, Math.min(10, ids.size()))) {
            Manifest m = loadManifest(id);
            text.append("\n").append(id).append("  ").append(m.timestamp).append("  ").append(m.tag);
        }
        return text.toString();
    }

    public List<String> snapshotIds() throws IOException {
        List<String> ids = new ArrayList<>();
        try (var ds = Files.newDirectoryStream(snapshotDir, "*.json")) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                String id = name.substring(0, name.length() - 5);
                checkId(id);
                ids.add(id);
            }
        }
        ids.sort(Comparator.reverseOrder());
        return ids;
    }

    public Manifest loadManifest(String id) throws IOException {
        checkId(id);
        byte[] data = Files.readAllBytes(snapshotDir.resolve(id + ".json"));
        return decode(id, data, signer == null ? null : signature(id));
    }

    String signature(String id) throws IOException {
        checkId(id);
        return Files.readString(snapshotDir.resolve(id + ".sig"));
    }

    Manifest decode(String id, byte[] data, String signature) throws IOException {
        checkId(id);
        if (signer != null && !signer.verify(data, signature)) throw new IOException("Invalid signature: " + id);
        try {
            Manifest m = GSON.fromJson(new String(data, StandardCharsets.UTF_8), Manifest.class);
            if (m == null || !id.equals(m.id) || m.files == null || m.fileCount != m.files.size()) {
                throw new IOException("Invalid manifest: " + id);
            }
            for (var entry : m.files.entrySet()) {
                checkPath(entry.getKey());
                if (entry.getValue() == null) throw new IOException("Missing chunks");
                for (String h : entry.getValue()) ObjectStore.checkHash(h);
            }
            return m;
        } catch (JsonParseException e) {
            throw new IOException("Invalid manifest: " + id, e);
        }
    }

    // The JSON file is the commit marker, published last under the writer lock.
    void publish(String id, byte[] data, String signature) throws IOException {
        checkId(id);
        Path json = snapshotDir.resolve(id + ".json");
        if (Files.exists(json)) {
            if (!Arrays.equals(data, Files.readAllBytes(json))) throw new IOException("Snapshot ID collision: " + id);
            loadManifest(id);
            return;
        }
        if (signature != null) ObjectStore.atomicWrite(snapshotDir.resolve(id + ".sig"), signature.getBytes(StandardCharsets.US_ASCII));
        ObjectStore.atomicWrite(json, data);
    }

    ObjectStore objects() { return objectStore; }
}
