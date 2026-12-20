package com.obsidian.backup.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class BackupTest {
    @TempDir Path tmp;

    @Test void customStorageAndExclusions() throws Exception {
        Path world = Files.createDirectory(tmp.resolve("world"));
        Files.writeString(world.resolve("session.lock"), "ignore");
        Files.writeString(world.resolve("level.dat"), "data");
        Files.writeString(tmp.resolve("secret"), "token");
        Files.createSymbolicLink(tmp.resolve("link"), tmp.resolve("secret"));
        var config = ObsidianConfig.load(Files.writeString(tmp.resolve("settings"),
            "obsidian.storage_root=backups\nobsidian.exclude=secret, settings\n"));
        var engine = EmbeddedBackupEngine.open(tmp, config);
        var first = engine.backup("测试", true);
        assertEquals(List.of("world/level.dat"), engine.browse(first.snapshotId, null));
        var next = engine.backup(null, false);
        assertEquals(1, next.chunksDeduped);
        assertEquals(1, next.filesScanned);
        assertEquals("测试", EmbeddedBackupEngine.reader(tmp.resolve("backups")).loadManifest(first.snapshotId).tag);
        var staged = engine.stageRestore(first.snapshotId, "world/level.dat");
        assertEquals("data", Files.readString(staged.resolve("world/level.dat")));
        assertThrows(IOException.class, () -> engine.restoreTo(first.snapshotId, world, null));
        assertThrows(IOException.class, () -> engine.loadManifest("../world"));
    }

    @Test void scheduledBackupFlushesAndHonorsRetentionAfterRestart() throws Exception {
        var engine = new EmbeddedBackupEngine(tmp);
        Path file = Files.writeString(tmp.resolve("level.dat"), "manual");
        String manual = engine.backup("auto", true).snapshotId;
        Files.writeString(file, "old");
        var old = engine.automaticBackup();
        var config = ObsidianConfig.load(tmp.resolve("not-configured"));
        var log = new LinkedBlockingQueue<String>();
        Thread gameThread = Thread.currentThread();
        try (var scheduler = new BackupScheduler(engine, config, () -> {
            assertSame(gameThread, Thread.currentThread());
            try { Files.writeString(file, "new"); } catch (IOException e) { fail(e); }
        }, log::add)) {
            scheduler.tick();
            assertTrue(log.isEmpty());
            scheduler.tick(System.nanoTime() + TimeUnit.HOURS.toNanos(1));
            assertTrue(log.poll(5, TimeUnit.SECONDS).contains("自动备份完成"));
        }
        var reopened = new EmbeddedBackupEngine(tmp);
        assertEquals(1, reopened.prune(1, true));
        assertTrue(reopened.snapshotIds().contains(manual));
        assertFalse(reopened.snapshotIds().contains(old.snapshotId));
        assertEquals(2, reopened.verify().healthy);
        try (var objects = Files.list(tmp.resolve(".obsidian/objects"))) {
            assertEquals(2, objects.count());
        }
    }

    @Test void failedOrConcurrentBackupNeverPublishes() throws Exception {
        var engine = new EmbeddedBackupEngine(tmp);
        Files.writeString(tmp.resolve("file"), "block");
        try (var ignored = new RepositoryLock(tmp)) {
            assertThrows(IOException.class, () -> engine.backup("", true));
        }
        Thread.currentThread().interrupt();
        try {
            assertThrows(IOException.class, () -> engine.backup("", true));
        } finally {
            Thread.interrupted();
        }
        assertFalse(engine.isRunning());
        assertTrue(engine.snapshotIds().isEmpty());
    }

    @Test void pinSurvivesRestartAndExpires() throws Exception {
        var engine = new EmbeddedBackupEngine(tmp);
        Files.writeString(tmp.resolve("level.dat"), "shared");
        var first = engine.backup(null, true);
        engine.pin(first.snapshotId, 1);
        engine.automaticBackup();
        assertEquals(0, EmbeddedBackupEngine.reader(tmp).prune(1));
        Files.writeString(tmp.resolve(".obsidian/snapshots/" + first.snapshotId + ".pin"), "at=0\ndays=1");
        assertEquals(1, engine.prune(1));
        assertEquals(1, engine.verify().healthy);
    }

    @Test void missingSignatureStopsPruneAndRestore() throws Exception {
        var engine = new EmbeddedBackupEngine(tmp);
        Files.writeString(tmp.resolve("file"), "block");
        var first = engine.backup("", true);
        engine.backup("", true);
        Files.delete(tmp.resolve(".obsidian/snapshots/" + first.snapshotId + ".sig"));
        assertThrows(IOException.class, () -> engine.prune(1));
        assertThrows(IOException.class, () -> engine.verify());
        assertThrows(IOException.class, () -> engine.stageRestore(first.snapshotId, null));
        assertEquals(2, engine.snapshotIds().size());
    }

    @Test void incrementalPullAndIndependentRecovery() throws Exception {
        Path source = Files.createDirectory(tmp.resolve("source"));
        Path dest = tmp.resolve("dest");
        var engine = new EmbeddedBackupEngine(source);
        byte[] region = new byte[512 * 1024];
        new Random(42).nextBytes(region);
        Files.write(source.resolve("region"), region);
        Files.writeString(source.resolve("文件"), "first");
        Files.createFile(source.resolve("empty"));
        var first = engine.backup("", true);
        assertEquals(region.length + 5, transfer(source, dest, "latest").bytes());
        Files.writeString(source.resolve("文件"), "second");
        var second = engine.backup("", true);
        assertEquals(6, transfer(source, dest, "all").bytes());
        assertEquals(0, transfer(source, dest, second.snapshotId).chunks());
        var replica = EmbeddedBackupEngine.reader(dest);
        assertEquals(2, replica.snapshotIds().size());
        assertFalse(Files.exists(dest.resolve(".obsidian/keys/sign.key")));
        var damaged = replica.loadManifest(second.snapshotId).files.get("文件").get(0);
        Files.writeString(dest.resolve(".obsidian/objects/" + damaged), "bad");
        assertEquals(1, replica.verify().corrupted);
        Path output = tmp.resolve("recovered");
        assertThrows(IOException.class, () -> replica.restoreTo(second.snapshotId, output, null));
        assertFalse(Files.exists(output));
        assertEquals(1, transfer(source, dest, "latest").chunks());
        engine.prune(1);
        replica.restoreTo(first.snapshotId, output, null);
        assertEquals("first", Files.readString(output.resolve("文件")));
        assertArrayEquals(region, Files.readAllBytes(output.resolve("region")));
        assertEquals(0, Files.size(output.resolve("empty")));
        assertEquals(0, replica.verify().corrupted);
    }

    @Test void disabledTimerAndProtectedSharedObjects() throws Exception {
        var config = ObsidianConfig.load(Files.writeString(tmp.resolve("settings"),
            "obsidian.auto_backup_minutes=0\n"));
        var engine = new EmbeddedBackupEngine(tmp);
        try (var timer = new BackupScheduler(engine, config, () -> fail("timer disabled"), msg -> fail(msg))) {
            timer.tick(System.nanoTime() + TimeUnit.DAYS.toNanos(1));
        }
        var a = engine.automaticBackup();
        var b = engine.backup("manual", true);
        engine.automaticBackup();
        assertEquals(1, engine.prune(1, true));
        assertFalse(engine.snapshotIds().contains(a.snapshotId));
        assertTrue(engine.snapshotIds().contains(b.snapshotId));
        assertEquals(1, engine.verify().healthy);
    }

    @Test void invalidTransferCannotPublish() throws Exception {
        Path source = Files.createDirectory(tmp.resolve("source"));
        Files.writeString(source.resolve("file"), "contents");
        var engine = new EmbeddedBackupEngine(source);
        engine.backup("", true);
        var req = new ByteArrayOutputStream();
        var out = new DataOutputStream(req);
        out.writeInt(0x4f425301);
        out.writeUTF("latest");
        out.writeBoolean(true);
        var response = new ByteArrayOutputStream();
        RemoteSync.serve(source, new ByteArrayInputStream(req.toByteArray()), response);
        byte[] data = response.toByteArray();
        Path dest = tmp.resolve("dest");
        assertThrows(IOException.class, () -> RemoteSync.receive(dest, "latest",
            new ByteArrayInputStream(data, 0, data.length - 1), OutputStream.nullOutputStream()));
        data[data.length - 1] ^= 1;
        assertThrows(IOException.class, () -> RemoteSync.receive(dest, "latest",
            new ByteArrayInputStream(data), OutputStream.nullOutputStream()));
        assertTrue(EmbeddedBackupEngine.reader(dest).snapshotIds().isEmpty());
        assertEquals(1, transfer(source, dest, "latest").chunks());
        data[8] ^= 1; // key differs from the pinned identity
        var error = assertThrows(IOException.class, () -> RemoteSync.receive(dest, "latest",
            new ByteArrayInputStream(data), OutputStream.nullOutputStream()));
        assertTrue(error.getMessage().contains("key changed"));
        assertThrows(IOException.class, () -> RemoteSync.pull(dest, "-oBadHost", "all"));
    }

    private static RemoteSync.Result transfer(Path source, Path dest, String selection) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try (var request = new PipedInputStream(65536); var response = new PipedInputStream(65536);
             var sender = new PipedOutputStream(response); var receiver = new PipedOutputStream(request)) {
            var serve = executor.submit(() -> {
                try (sender) { RemoteSync.serve(source, request, sender); }
                return null;
            });
            var result = RemoteSync.receive(dest, selection, response, receiver);
            serve.get(5, TimeUnit.SECONDS);
            return result;
        } finally {
            executor.shutdownNow();
        }
    }
}
