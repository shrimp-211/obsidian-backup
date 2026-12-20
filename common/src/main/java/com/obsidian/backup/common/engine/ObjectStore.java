package com.obsidian.backup.common.engine;

import java.io.IOException;
import java.nio.file.*;
import java.util.Set;
import java.util.regex.Pattern;

/** Immutable CAS objects. The committed manifests, not process-local counters, own them. */
public final class ObjectStore {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    public static final int MAX_CHUNK = 256 * 1024;
    private final Path objectsDir;

    public ObjectStore(Path root) throws IOException {
        objectsDir = root.resolve(".obsidian/objects");
        Files.createDirectories(objectsDir);
    }

    public static void checkHash(String hash) throws IOException {
        if (hash == null || !HASH.matcher(hash).matches()) throw new IOException("Invalid chunk hash");
    }

    public static void atomicWrite(Path target, byte[] bytes) throws IOException {
        Path tmp = Files.createTempFile(target.getParent(), ".writing-", ".tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Store verified content, replacing damaged copies. */
    public void put(String hash, byte[] data) throws IOException {
        checkHash(hash);
        if (data.length == 0 || data.length > MAX_CHUNK || !ChunkEngine.hashOf(data).equals(hash)) {
            throw new IOException("Invalid chunk: " + hash);
        }
        atomicWrite(objectsDir.resolve(hash), data);
    }

    public byte[] get(String hash) throws IOException {
        checkHash(hash);
        try (var in = Files.newInputStream(objectsDir.resolve(hash), LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = in.readNBytes(MAX_CHUNK + 1);
            if (data.length == 0 || data.length > MAX_CHUNK || !ChunkEngine.hashOf(data).equals(hash)) {
                throw new IOException("Corrupt chunk: " + hash);
            }
            return data;
        }
    }

    public boolean healthy(String hash) {
        try {
            get(hash);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public long size(String hash) throws IOException {
        checkHash(hash);
        return Files.size(objectsDir.resolve(hash));
    }

    /** Caller holds the repository writer lock and has validated every remaining manifest. */
    public void gc(Set<String> live) throws IOException {
        try (var objects = Files.newDirectoryStream(objectsDir)) {
            for (Path file : objects) {
                String hash = file.getFileName().toString();
                if (HASH.matcher(hash).matches() && !live.contains(hash)) Files.delete(file);
            }
        }
    }
}
