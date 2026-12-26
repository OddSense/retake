package com.studiobing.retake;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import org.jspecify.annotations.Nullable;

/**
 * {@code /retake moderator set <player>}: makes someone else the {@link Moderator}, for when the wrong one came in first, or
 * went away with the menu open. An operator can do that, whoever opened the world to their friends, and the moderator.
 *
 * <p>Everyone's game knows of the command, and who may use it is only looked at when somebody does. The game's own way, to
 * hide it from everyone else, takes nothing but permission levels from 26.4 on, and who's the moderator isn't one.
 *
 * <p>{@code /retake check} belongs to a game, but it's in here all the same: a game with a command of its own by this name
 * answers everything that starts with it, and the other one would never get to the world.
 */
final class RetakeCommand {
    static void prepare() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(all()));
    }

    static LiteralArgumentBuilder<CommandSourceStack> all() {
        LiteralArgumentBuilder<CommandSourceStack> all = Commands.literal("retake")
                .then(Commands.literal("moderator").then(Commands.literal("set").then(Commands.argument("player", EntityArgument.player())
                        .executes(ctx -> set(ctx.getSource(), EntityArgument.getPlayer(ctx, "player"))))));
        if (Side.here.hosted()) all.then(Commands.literal("check").executes(ctx -> check(ctx.getSource())));
        return all;
    }

    private static boolean allowed(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER) || opened(source, player)
                || player != null && Moderator.is(player.connection);
    }

    /** Whether it's this player's own world. */
    private static boolean opened(CommandSourceStack source, @Nullable ServerPlayer player) {
        return player != null && source.getServer().isSingleplayerOwner(player.nameAndId());
    }

    private static int check(CommandSourceStack source) {
        if (!opened(source, source.getPlayer())) return 0;
        Side.here.check();
        return 1;
    }

    private static int set(CommandSourceStack source, ServerPlayer player) {
        if (!allowed(source)) {
            source.sendFailure(Component.translatableWithFallback("retake.moderator.not_allowed", "Can't change the Retake Moderator"));
            return 0;
        }
        // Someone who has only just come in: their game hasn't answered yet.
        if (Party.guest(player.getUUID()) == null && !opened(source, player)) {
            source.sendFailure(Component.translatableWithFallback("retake.moderator.later", "Try again later"));
            return 0;
        }
        Side.here.run(() -> Moderator.handOver(player.getUUID()));
        source.sendSuccess(() -> Component.translatableWithFallback("retake.moderator.set", "%s is now Retake Moderator", player.getName()), false);
        return 1;
    }

    private RetakeCommand() {
    }
}
