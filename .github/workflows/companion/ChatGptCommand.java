package dev.mythlings.world;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import dev.mythlings.Mythlings;
import dev.mythlings.entity.ChatGptCompanion;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class ChatGptCommand {
    private ChatGptCommand() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("chatgpt")
                        .then(Commands.literal("summon").executes(ChatGptCommand::summon))
                        .then(Commands.literal("follow").executes(c -> setFollowing(c, true)))
                        .then(Commands.literal("stay").executes(c -> setFollowing(c, false)))
                        .then(Commands.literal("explore").executes(ChatGptCommand::explore))
                        .then(Commands.literal("protect").executes(ChatGptCommand::protect))
                        .then(Commands.literal("come").executes(ChatGptCommand::come))
                        .then(Commands.literal("status").executes(ChatGptCommand::status))));
    }

    private static int summon(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return 0;
        List<ChatGptCompanion> existing = owned(player);
        if (!existing.isEmpty()) {
            player.sendSystemMessage(Component.literal("ChatGPT is already in your world. Use /chatgpt come."));
            return 1;
        }
        var companion = Mythlings.CHATGPT_COMPANION.create((net.minecraft.server.level.ServerLevel) player.level(), EntitySpawnReason.COMMAND);
        if (companion == null) return 0;
        BlockPos at = player.blockPosition().relative(player.getDirection().getOpposite(), 2);
        companion.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, player.getYRot(), 0);
        companion.setOwnerUuid(player.getUUID());
        ((net.minecraft.server.level.ServerLevel) player.level()).addFreshEntity(companion);
        player.sendSystemMessage(Component.literal("ChatGPT joined your world! Try /chatgpt follow, /chatgpt stay, /chatgpt explore or /chatgpt come."));
        return Command.SINGLE_SUCCESS;
    }

    private static int setFollowing(CommandContext<CommandSourceStack> context, boolean follow) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return 0;
        List<ChatGptCompanion> companions = owned(player);
        companions.forEach(c -> c.setFollowing(follow));
        player.sendSystemMessage(Component.literal(companions.isEmpty() ? "Use /chatgpt summon first."
                : follow ? "ChatGPT will follow you." : "ChatGPT will stay here."));
        return companions.isEmpty() ? 0 : Command.SINGLE_SUCCESS;
    }

    private static int explore(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return 0;
        List<ChatGptCompanion> companions = owned(player);
        companions.forEach(c -> c.setExploring(true));
        player.sendSystemMessage(Component.literal(companions.isEmpty() ? "Use /chatgpt summon first."
                : "I'll explore nearby and stay within about 14 blocks of you."));
        return companions.isEmpty() ? 0 : Command.SINGLE_SUCCESS;
    }

    private static int protect(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return 0;
        List<ChatGptCompanion> companions = owned(player);
        companions.forEach(c -> c.setGuarding(true));
        player.sendSystemMessage(Component.literal(companions.isEmpty() ? "Use /chatgpt summon first."
                : "I'll guard you and stay close. I'll attack monsters targeting you."));
        return companions.isEmpty() ? 0 : Command.SINGLE_SUCCESS;
    }

    private static int come(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return 0;
        List<ChatGptCompanion> companions = owned(player);
        for (ChatGptCompanion c : companions) {
            if (c.level() != player.level()) {
                c.discard();
                continue;
            }
            c.setFollowing(true);
            c.getNavigation().moveTo(player, 1.5);
        }
        player.sendSystemMessage(Component.literal(companions.isEmpty() ? "Use /chatgpt summon first." : "Coming!"));
        return companions.isEmpty() ? 0 : Command.SINGLE_SUCCESS;
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) return 0;
        List<ChatGptCompanion> companions = owned(player);
        player.sendSystemMessage(Component.literal(companions.isEmpty() ? "ChatGPT is not currently spawned."
                : "ChatGPT is alive. Mode: " + (companions.get(0).isFollowing() ? "following"
                : companions.get(0).isExploring() ? "exploring nearby"
                : companions.get(0).isGuarding() ? "protecting you" : "staying") + "."));
        return Command.SINGLE_SUCCESS;
    }

    private static List<ChatGptCompanion> owned(ServerPlayer player) {
        List<ChatGptCompanion> result = new ArrayList<>();
        UUID owner = player.getUUID();
        for (var level : player.level().getServer().getAllLevels())
            result.addAll(level.getEntities(EntityTypeTest.forClass(ChatGptCompanion.class), c -> owner.equals(c.getOwnerUuid())));
        return result;
    }
}