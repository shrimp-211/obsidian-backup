package com.obsidian.backup.common;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BackupCommandsTest {
    private static CommandDispatcher<Integer> commands(boolean occupied) {
        var dispatcher = new CommandDispatcher<Integer>();
        if (occupied) dispatcher.register(LiteralArgumentBuilder.<Integer>literal("ob").executes(ctx -> 42));
        var root = LiteralArgumentBuilder.<Integer>literal(BackupCommands.NAME).requires(level -> level >= 2)
            .then(LiteralArgumentBuilder.<Integer>literal("backup").executes(ctx -> 2)
                .then(LiteralArgumentBuilder.<Integer>literal("--tag")
                    .then(RequiredArgumentBuilder.<Integer, String>argument("tag", StringArgumentType.string())
                        .executes(ctx -> StringArgumentType.getString(ctx, "tag").length()))));
        BrigadierCommands.register(dispatcher, root, ctx -> 1);
        return dispatcher;
    }

    @Test void shortAndLongNamesHaveSameHelpArgumentsAndPermissions() throws Exception {
        var dispatcher = commands(false);
        for (String name : new String[]{"obackup", "ob"}) {
            assertEquals(1, dispatcher.execute(name, 2));
            assertEquals(1, dispatcher.execute(name + " help", 2));
            assertEquals(2, dispatcher.execute(name + " backup", 2));
            assertEquals(6, dispatcher.execute(name + " backup --tag update", 2));
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(name, 1));
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(name + " backup", 1));
            var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse(name + " ba", 2)).get();
            assertTrue(suggestions.getList().stream().anyMatch(s -> s.getText().equals("backup")));
        }
        assertFalse(BackupCommands.help(false).stream().anyMatch(s -> s.contains("/ob list")));
    }

    @Test void existingShortCommandIsNotReplaced() throws Exception {
        var dispatcher = commands(true);
        assertEquals(42, dispatcher.execute("ob", 2));
        assertEquals(2, dispatcher.execute("obackup backup", 2));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("ob backup", 2));
    }
}
