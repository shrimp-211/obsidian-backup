package com.obsidian.backup.fabric;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

import java.nio.file.Path;

/**
 * Minecraft version-specific compatibility shim (1.21.1).
 *
 * Shared by targets using integer operator levels.
 */
public final class McCompat {
    private McCompat() {}

    public static Path serverRoot(MinecraftServer server) {
        return Path.of(server.getServerDirectory().toString());
    }

    public static void save(MinecraftServer server) {
        server.saveEverything(true, true, true);
    }

    /** True if the command source is OP level 2 or above. */
    public static boolean isOp(CommandSourceStack source) {
        return source.hasPermission(2);
    }
}
