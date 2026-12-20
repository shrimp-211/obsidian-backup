package com.obsidian.backup.common;

import java.io.IOException;
import java.nio.file.Path;

/** Offline snapshots, read-only SSH source, and standalone recovery on a backup host. */
public final class BackupCli {
    private static final String USAGE = """
        java -jar obsidian-cli.jar backup SERVER_ROOT [TAG]
        java -jar obsidian-cli.jar serve STORAGE_ROOT  (SSH forced command)
        java -jar obsidian-cli.jar pull DEST SSH_ALIAS [latest|all|ID]
        java -jar obsidian-cli.jar list STORAGE_ROOT
        java -jar obsidian-cli.jar verify STORAGE_ROOT
        java -jar obsidian-cli.jar restore STORAGE_ROOT latest|ID NEW_DIRECTORY [FILE]
        java -jar obsidian-cli.jar pin STORAGE_ROOT ID DAYS
        java -jar obsidian-cli.jar prune STORAGE_ROOT KEEP
        """;

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Exception e) {
            System.err.println("Obsidian: " + e.getMessage());
            System.exit(1);
        }
    }

    static void run(String... args) throws Exception {
        if (args.length == 0 || args[0].equals("--help")) {
            System.out.print(USAGE);
            return;
        }
        int min = switch (args[0]) {
            case "backup", "serve", "list", "verify" -> 2;
            case "pull", "prune" -> 3;
            case "pin", "restore" -> 4;
            default -> throw new IllegalArgumentException(USAGE);
        };
        boolean optional = args[0].equals("pull") || args[0].equals("backup") || args[0].equals("restore");
        if (args.length < min || args.length > min + (optional ? 1 : 0)) throw new IllegalArgumentException(USAGE);
        Path root = Path.of(args[1]);
        switch (args[0]) {
            case "backup" -> {
                var engine = EmbeddedBackupEngine.open(root, ObsidianConfig.load(root.resolve("config/obsidian.properties")));
                var result = engine.backup(args.length == 3 ? args[2] : "", true);
                System.out.printf("%s files=%d bytes=%d reused=%d/%d%n", result.snapshotId, result.filesScanned,
                    result.bytesProcessed, result.chunksDeduped, result.chunksTotal);
            }
            case "serve" -> RemoteSync.serve(root, System.in, System.out);
            case "pull" -> {
                var result = RemoteSync.pull(root, args[2], args.length == 4 ? args[3] : "latest");
                System.out.printf("snapshots=%d transferred_chunks=%d bytes=%d%n", result.snapshots(), result.chunks(), result.bytes());
            }
            case "list" -> {
                var engine = EmbeddedBackupEngine.reader(root);
                for (String id : engine.snapshotIds()) {
                    var m = engine.loadManifest(id);
                    System.out.printf("%s %s files=%d bytes=%d %s%n", m.id, m.timestamp, m.fileCount, m.bytes, m.tag);
                }
            }
            case "verify" -> {
                var v = EmbeddedBackupEngine.reader(root).verify();
                System.out.printf("checked=%d healthy=%d corrupted=%d%n", v.checked, v.healthy, v.corrupted);
                if (v.corrupted > 0) throw new IOException("Damaged repository");
            }
            case "restore" -> {
                var engine = EmbeddedBackupEngine.reader(root);
                if (args[2].equals("all")) throw new IllegalArgumentException(USAGE);
                var id = RemoteSync.select(engine, args[2]).get(0);
                System.out.println(engine.restoreTo(id, Path.of(args[3]), args.length == 5 ? args[4] : null));
            }
            case "pin" -> {
                EmbeddedBackupEngine.reader(root).pin(args[2], Integer.parseInt(args[3]));
                System.out.println("pinned=" + args[2]);
            }
            case "prune" -> System.out.println("removed=" + EmbeddedBackupEngine.reader(root).prune(Integer.parseInt(args[2])));
        }
    }
}
