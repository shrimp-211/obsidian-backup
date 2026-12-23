package com.obsidian.backup.common;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

/** Shared registration for Fabric, Forge and NeoForge. Bukkit uses plugin.yml. */
public final class BrigadierCommands {
    private BrigadierCommands() {}

    public static <S> void register(CommandDispatcher<S> dispatcher, LiteralArgumentBuilder<S> root,
                                    Command<S> help) {
        root.executes(help).then(LiteralArgumentBuilder.<S>literal("help").executes(help));
        var main = dispatcher.register(root);
        if (dispatcher.getRoot().getChild(BackupCommands.ALIAS) == null) {
            // Redirects only process further arguments. The bare alias also needs an executor,
            // and must check the same permissions before the dispatcher follows the redirect.
            dispatcher.register(LiteralArgumentBuilder.<S>literal(BackupCommands.ALIAS)
                .requires(main.getRequirement()).executes(help).redirect(main));
        }
    }
}
