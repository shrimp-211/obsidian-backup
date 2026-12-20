package com.obsidian.backup.fabric;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.Permissions;

import java.nio.file.Path;

/**
 * Minecraft version-specific compatibility shim (1.21.11).
 *
 * MC 1.21.11 uses the {@code Permission}
 * object system. {@code GAMEMASTER} corresponds to the old level 2.
 */
public final class McCompat {
    private McCompat() {}

    public static Path serverRoot(MinecraftServer server) {
        return server.getServerDirectory();
    }

    public static void save(MinecraftServer server) {
        server.saveEverything(true, true, true);
    }

    /** True if the command source is OP level 2 (gamemaster) or above. */
    public static boolean isOp(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }
}
