package com.obsidian.backup.common;

import com.obsidian.backup.common.engine.ObjectStore;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * One read-only session over authenticated SSH stdio. No listener or remote paths.
 * For each signed manifest the receiver replies with one flag per distinct hash,
 * in manifest order. No arbitrary object lookup, per-chunk round trips or archive.
 */
public final class RemoteSync {
    private static final int MAGIC = 0x4f425301; // OBS v1
    private static final int MAX_MANIFEST = 128 * 1024 * 1024;
    private static final int MAX_SNAPSHOTS = 100_000;

    private RemoteSync() {}

    public record Result(int snapshots, long chunks, long bytes) {}

    public static Result pull(Path destination, String host, String selection) throws IOException, InterruptedException {
        if (!host.matches("[a-zA-Z0-9_][a-zA-Z0-9_@.-]*")) throw new IOException("Use an SSH host alias");
        Process ssh = new ProcessBuilder("ssh", "-T", "-oBatchMode=yes", "-oStrictHostKeyChecking=yes",
            "-oConnectTimeout=15", "-oServerAliveInterval=30", "-oServerAliveCountMax=3",
            host, "obsidian-pull").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            Result result;
            try (var in = ssh.getInputStream(); var out = ssh.getOutputStream()) {
                result = receive(destination, selection, in, out);
            }
            if (ssh.waitFor() != 0) throw new IOException("SSH transfer failed");
            return result;
        } finally {
            ssh.destroyForcibly();
        }
    }

    /** Only run as an SSH forced command with a fixed repository root. */
    static void serve(Path root, InputStream input, OutputStream output) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(input));
        var out = new DataOutputStream(new BufferedOutputStream(output));
        if (in.readInt() != MAGIC) throw new IOException("Incompatible pull protocol");
        String selection = in.readUTF();
        var source = EmbeddedBackupEngine.reader(root);
        var ids = select(source, selection);
        out.writeInt(MAGIC);
        writeBlock(out, Files.readAllBytes(root.resolve(".obsidian/keys/sign.pub")));
        out.writeInt(ids.size());
        for (String id : ids) {
            Path path = root.resolve(".obsidian/snapshots/" + id + ".json");
            if (Files.size(path) > MAX_MANIFEST) throw new IOException("Manifest too large: " + id);
            byte[] data = Files.readAllBytes(path);
            String signature = source.signature(id);
            var hashes = source.decode(id, data, signature).hashes();
            out.writeUTF(id);
            out.writeUTF(signature);
            writeBlock(out, data);
            out.flush();
            byte[] requested = new byte[hashes.size()];
            in.readFully(requested);
            int i = 0;
            for (String hash : hashes) {
                if (requested[i++] == 1) writeBlock(out, source.objects().get(hash));
            }
            out.flush();
        }
        out.flush();
    }

    static List<String> select(EmbeddedBackupEngine engine, String selection) throws IOException {
        if (!selection.equals("all") && !selection.equals("latest")) {
            EmbeddedBackupEngine.checkId(selection);
            return List.of(selection);
        }
        List<String> ids = engine.snapshotIds();
        if (ids.isEmpty()) throw new IOException("No snapshots");
        return selection.equals("all") ? ids : List.of(ids.get(0));
    }

    static Result receive(Path root, String selection, InputStream input, OutputStream output) throws IOException {
        var in = new DataInputStream(new BufferedInputStream(input));
        var out = new DataOutputStream(new BufferedOutputStream(output));
        try (var ignored = new RepositoryLock(root)) {
            out.writeInt(MAGIC);
            out.writeUTF(selection);
            out.flush();
            if (in.readInt() != MAGIC) throw new IOException("Incompatible pull protocol");
            byte[] pub = readBlock(in, 512);
            int count = in.readInt();
            if (count < 1 || count > MAX_SNAPSHOTS || (!selection.equals("all") && count != 1)) {
                throw new IOException("Invalid snapshot count");
            }
            // First use is authenticated by the SSH host key. Pin this world's signing
            // key too, so an incorrect host alias cannot mix two repositories.
            Path keys = Files.createDirectories(root.resolve(".obsidian/keys"));
            if (Files.exists(keys.resolve("sign.key"))) throw new IOException("Cannot pull into a signing repository");
            Path pinned = keys.resolve("sign.pub");
            if (!Files.exists(pinned)) {
                SnapshotSigner.verifier(pub);
                ObjectStore.atomicWrite(pinned, pub);
            }
            if (!Arrays.equals(pub, Files.readAllBytes(pinned))) throw new IOException("Snapshot public key changed");
            Files.createDirectories(root.resolve(".obsidian/objects"));
            Files.createDirectories(root.resolve(".obsidian/snapshots"));
            var replica = EmbeddedBackupEngine.reader(root);
            long bytes = 0, chunks = 0;
            Set<String> verified = new HashSet<>();
            for (int i = 0; i < count; i++) {
                String id = in.readUTF();
                if (!selection.equals("latest") && !selection.equals("all") && !selection.equals(id)) {
                    throw new IOException("Unexpected snapshot ID");
                }
                String signature = in.readUTF();
                byte[] data = readBlock(in, MAX_MANIFEST);
                var hashes = replica.decode(id, data, signature).hashes();
                List<String> missing = new ArrayList<>();
                for (String hash : hashes) {
                    boolean need = verified.add(hash) && !replica.objects().healthy(hash);
                    out.writeBoolean(need);
                    if (need) missing.add(hash);
                }
                out.flush();
                for (String hash : missing) {
                    byte[] chunk = readBlock(in, ObjectStore.MAX_CHUNK);
                    replica.objects().put(hash, chunk);
                    bytes += chunk.length;
                    chunks++;
                }
                replica.publish(id, data, signature);
            }
            return new Result(count, chunks, bytes);
        } catch (EOFException e) {
            throw new IOException("Transfer interrupted. Check SSH and the source snapshot, then retry", e);
        }
    }

    private static void writeBlock(DataOutputStream out, byte[] data) throws IOException {
        out.writeInt(data.length);
        out.write(data);
    }

    private static byte[] readBlock(DataInputStream in, int limit) throws IOException {
        int length = in.readInt();
        if (length < 1 || length > limit) throw new IOException("Invalid block length: " + length);
        byte[] data = new byte[length];
        in.readFully(data);
        return data;
    }
}
