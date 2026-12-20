package com.obsidian.backup.fabric;

import net.minecraft.commands.CommandSourceStack;

/**
 * Minecraft version-specific compatibility shim (1.21.1).
 *
 * Shared by targets using integer operator levels.
 */
public final class McCompat {
    private McCompat() {}

    /** True if the command source is OP level 2 or above. */
    public static boolean isOp(CommandSourceStack source) {
        return source.hasPermission(2);
    }
}
