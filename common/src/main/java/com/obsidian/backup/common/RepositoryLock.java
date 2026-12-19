package com.obsidian.backup.common;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;

/** One writer across the mod, CLI and overlapping scheduled pulls. */
final class RepositoryLock implements Closeable {
    private final FileChannel channel;

    RepositoryLock(Path root) throws IOException {
        Path dir = Files.createDirectories(root.resolve(".obsidian"));
        channel = FileChannel.open(dir.resolve("writer.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() == null) throw new IOException("Backup repository busy");
        } catch (OverlappingFileLockException e) {
            channel.close();
            throw new IOException("Backup repository busy", e);
        } catch (IOException e) {
            channel.close();
            throw e;
        }
    }

    @Override public void close() throws IOException {
        channel.close();
    }
}
