package com.obsidian.backup.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Arrays;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Configuration shared across all loader implementations.
 *
 * Precedence (highest first):
 *   1. JVM system properties (-Dobsidian.*)
 *   2. Config file (loader-specific path, see below)
 *   3. Built-in defaults
 *
 * Config file location follows Minecraft conventions:
 *   - Mods (Fabric/Forge/NeoForge): config/obsidian.properties
 *   - Plugins (Bukkit/Paper): plugins/ObsidianBackup/config.properties
 *
 * The default engine is EMBEDDED (in-mod, no external process). Set
 * `engine=sidecar` in the config file to use the high-performance Rust sidecar.
 */
public class ObsidianConfig {

    public enum Engine { SIDECAR, EMBEDDED }

    private static final String CONFIG_FILE = "config/obsidian.properties";

    private final String sidecarSocketPath;
    private final String authToken;
    private final long connectTimeoutMs;
    private final long requestTimeoutMs;
    private final boolean enableBossBar;
    private final boolean enableChatOutput;
    private final String permissionsBase;
    private final Engine engine;
    private final long autoBackupIntervalMinutes;
    private final int autoBackupKeep;
    private final Path storageRoot;
    private final List<String> excludes;

    public ObsidianConfig(String sidecarSocketPath, String authToken, long connectTimeoutMs,
                          boolean enableBossBar, boolean enableChatOutput, String permissionsBase,
                          Engine engine, long autoBackupIntervalMinutes, int autoBackupKeep) {
        this(sidecarSocketPath, authToken, connectTimeoutMs, enableBossBar, enableChatOutput,
            permissionsBase, engine, autoBackupIntervalMinutes, autoBackupKeep, Path.of("."), List.of(), 1800000);
    }

    private ObsidianConfig(String sidecarSocketPath, String authToken, long connectTimeoutMs,
                           boolean enableBossBar, boolean enableChatOutput, String permissionsBase,
                           Engine engine, long autoBackupIntervalMinutes, int autoBackupKeep,
                           Path storageRoot, List<String> excludes, long requestTimeoutMs) {
        if (connectTimeoutMs <= 0 || requestTimeoutMs <= 0) {
            throw new IllegalArgumentException("IPC timeouts must be positive");
        }
        this.requestTimeoutMs = requestTimeoutMs;
        if (autoBackupIntervalMinutes < 0 || autoBackupKeep < 0) {
            throw new IllegalArgumentException("Backup interval and retention cannot be negative");
        }
        this.storageRoot = storageRoot;
        this.excludes = excludes;
        this.sidecarSocketPath = sidecarSocketPath;
        this.authToken = authToken;
        this.connectTimeoutMs = connectTimeoutMs;
        this.enableBossBar = enableBossBar;
        this.enableChatOutput = enableChatOutput;
        this.permissionsBase = permissionsBase;
        this.engine = engine;
        this.autoBackupIntervalMinutes = autoBackupIntervalMinutes;
        this.autoBackupKeep = autoBackupKeep;
    }

    public String sidecarSocketPath() { return sidecarSocketPath; }
    public String authToken() { return authToken; }
    public long connectTimeoutMs() { return connectTimeoutMs; }
    public long requestTimeoutMs() { return requestTimeoutMs; }
    public boolean enableBossBar() { return enableBossBar; }
    public boolean enableChatOutput() { return enableChatOutput; }
    public String permissionsBase() { return permissionsBase; }
    public Engine engine() { return engine; }
    public long autoBackupIntervalMinutes() { return autoBackupIntervalMinutes; }
    public int autoBackupKeep() { return autoBackupKeep; }

    public Path storageRoot() { return storageRoot; }
    public List<String> excludes() { return excludes; }

    public boolean isEmbedded() { return engine == Engine.EMBEDDED; }

    /** Load config from the server-root config file + system properties. */
    public static ObsidianConfig load() {
        return load(Paths.get(CONFIG_FILE));
    }

    /** Load config, reading the given config file first (system props override). */
    public static ObsidianConfig load(Path configFile) {
        Properties file = new Properties();
        if (Files.exists(configFile)) {
            try (var in = Files.newBufferedReader(configFile, StandardCharsets.UTF_8)) {
                file.load(in);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException("Cannot read " + configFile, e);
            }
        }
        return new ObsidianConfig(
            prop("obsidian.socket", file, ".obsidian/ipc/obsidian.sock"),
            prop("obsidian.token", file, "obsidian-default-token"),
            Long.parseLong(prop("obsidian.connect_timeout", file, "5000")),
            !"false".equals(prop("obsidian.bossbar", file, "true")),
            !"false".equals(prop("obsidian.chat", file, "true")),
            "obsidian.admin",
            "sidecar".equalsIgnoreCase(prop("obsidian.engine", file, "embedded"))
                ? Engine.SIDECAR : Engine.EMBEDDED,
            Long.parseLong(prop("obsidian.auto_backup_minutes", file, "30")),
            Integer.parseInt(prop("obsidian.auto_backup_keep", file, "10")),
            Path.of(prop("obsidian.storage_root", file, ".")),
            Arrays.stream(prop("obsidian.exclude", file, "").split(","))
                .map(String::trim).filter(v -> !v.isEmpty()).toList(),
            Long.parseLong(prop("obsidian.request_timeout", file, "1800000"))
        );
    }

    /** System property takes precedence over the config file. */
    private static String prop(String key, Properties file, String def) {
        String sys = System.getProperty(key);
        if (sys != null) return sys;
        return file.getProperty(key, def);
    }
}
