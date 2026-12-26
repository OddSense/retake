package com.studiobing.retake;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.DefaultPermissions;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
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

    static LiteralArgumentBuilder<ServerCommandSource> all() {
        LiteralArgumentBuilder<ServerCommandSource> all = CommandManager.literal("retake")
                .then(CommandManager.literal("moderator").then(CommandManager.literal("set").then(CommandManager.argument("player", EntityArgumentType.player())
                        .executes(ctx -> set(ctx.getSource(), EntityArgumentType.getPlayer(ctx, "player"))))));
        if (Side.here.hosted()) all.then(CommandManager.literal("check").executes(ctx -> check(ctx.getSource())));
        return all;
    }

    private static boolean allowed(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        return source.getPermissions().hasPermission(DefaultPermissions.GAMEMASTERS) || opened(source, player)
                || player != null && Moderator.is(player.networkHandler);
    }

    /** Whether it's this player's own world. */
    private static boolean opened(ServerCommandSource source, @Nullable ServerPlayerEntity player) {
        return player != null && source.getServer().isHost(player.getPlayerConfigEntry());
    }

    private static int check(ServerCommandSource source) {
        if (!opened(source, source.getPlayer())) return 0;
        Side.here.check();
        return 1;
    }

    private static int set(ServerCommandSource source, ServerPlayerEntity player) {
        if (!allowed(source)) {
            source.sendError(Text.translatableWithFallback("retake.moderator.not_allowed", "Can't change the Retake Moderator"));
            return 0;
        }
        // Someone who has only just come in: their game hasn't answered yet.
        if (Party.guest(player.getUuid()) == null && !opened(source, player)) {
            source.sendError(Text.translatableWithFallback("retake.moderator.later", "Try again later"));
            return 0;
        }
        Side.here.run(() -> Moderator.handOver(player.getUuid()));
        source.sendFeedback(() -> Text.translatableWithFallback("retake.moderator.set", "%s is now Retake Moderator", player.getName()), false);
        return 1;
    }

    private RetakeCommand() {
    }
}
