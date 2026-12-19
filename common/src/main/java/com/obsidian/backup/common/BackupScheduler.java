package com.obsidian.backup.common;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Tick on the game thread for safe world saves. Scan and prune on a single background worker. */
public final class BackupScheduler implements AutoCloseable {
    private final EmbeddedBackupEngine engine;
    private final long interval;
    private final int keep;
    private final Runnable save;
    private final Consumer<String> log;
    private long last = System.nanoTime();
    private Thread worker;
    private volatile boolean closed;

    public BackupScheduler(EmbeddedBackupEngine engine, ObsidianConfig config, Runnable save, Consumer<String> log) {
        this.engine = engine;
        this.interval = TimeUnit.MINUTES.toNanos(config.autoBackupIntervalMinutes());
        this.keep = config.autoBackupKeep();
        this.save = save;
        this.log = log;
    }

    public void tick() {
        tick(System.nanoTime());
    }

    void tick(long now) {
        if (closed || interval == 0 || now - last < interval) return;
        last = now;
        if (engine.isRunning() || (worker != null && worker.isAlive())) return;
        try {
            save.run();
        } catch (RuntimeException e) {
            log.accept("自动存档失败，跳过本次备份 " + e);
            return;
        }
        worker = new Thread(() -> {
            try {
                var result = engine.automaticBackup();
                if (!closed && keep > 0) engine.prune(keep, true);
                log.accept("自动备份完成 " + result.snapshotId + " (" + result.filesScanned + " files)");
            } catch (Exception e) {
                log.accept("自动备份或清理失败 " + e);
            }
        }, "Obsidian-AutoBackup");
        worker.setDaemon(true);
        worker.start();
    }

    @Override public void close() {
        closed = true;
        engine.cancel();
        if (worker != null) worker.interrupt();
    }
}
