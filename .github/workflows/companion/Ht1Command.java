package dev.mythlings.world;

import dev.mythlings.companion.CompanionMod;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.mythlings.Mythlings;
import dev.mythlings.entity.Ht1CombatBot;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import com.mojang.brigadier.suggestion.Suggestions;

public final class Ht1Command {
    private Ht1Command() {}
    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("ht1")
                        .then(Commands.literal("summon").executes(Ht1Command::summon))
                        .then(Commands.literal("status").executes(Ht1Command::status))
                        .then(Commands.literal("dismiss").executes(Ht1Command::dismiss))
                        .then(Commands.literal("style").then(Commands.argument("style", StringArgumentType.word())
                                .suggests((ctx, builder) -> suggestModes(builder))
                                .executes(Ht1Command::style)))
                        .then(Commands.literal("mode").then(Commands.argument("mode", StringArgumentType.word())
                                .suggests((ctx, builder) -> suggestModes(builder))
                                .executes(Ht1Command::mode)))));
    }
    private static List<Ht1CombatBot> owned(ServerPlayer player) {
        List<Ht1CombatBot> result = new ArrayList<>();
        UUID id = player.getUUID();
        for (var level : player.level().getServer().getAllLevels())
            result.addAll(level.getEntities(EntityTypeTest.forClass(Ht1CombatBot.class), b -> id.equals(b.getOwnerUuid())));
        return result;
    }
    private static int summon(CommandContext<CommandSourceStack> c) {
        if (!(c.getSource().getEntity() instanceof ServerPlayer p)) return 0;
        if (!owned(p).isEmpty()) { p.sendSystemMessage(Component.literal("Your HT1 fighter is already summoned.")); return 1; }
        ServerLevel level = (ServerLevel)p.level();
        if (CompanionMod.HT1_COMBAT_BOT == null) {
            p.sendSystemMessage(Component.literal("HT1 could not spawn: its entity was not registered. Check that the Bots add-on is installed and loaded."));
            return 0;
        }
        Ht1CombatBot bot = CompanionMod.HT1_COMBAT_BOT.create(level, EntitySpawnReason.COMMAND);
        if (bot == null) {
            p.sendSystemMessage(Component.literal("HT1 could not be created. Check latest.log for the entity creation error."));
            return 0;
        }
        BlockPos at = p.blockPosition().relative(p.getDirection().getOpposite(), 2);
        bot.snapTo(at.getX()+0.5, at.getY(), at.getZ()+0.5, p.getYRot(), 0);
        bot.setOwnerUuid(p.getUUID());
        if (!level.addFreshEntity(bot)) {
            bot.discard();
            p.sendSystemMessage(Component.literal("HT1 spawn was rejected by the world. Move to open ground and try /ht1 summon again."));
            return 0;
        }
        p.sendSystemMessage(Component.literal("HT1 Fighter summoned. It is separate from ChatGPT. Use /ht1 mode auto, sword, axe, mace, crystal, anchor or spear."));
        return Command.SINGLE_SUCCESS;
    }
    private static CompletableFuture<Suggestions> suggestModes(
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        for (String mode : List.of("auto", "sword", "axe", "mace", "crystal", "anchor", "spear"))
            builder.suggest(mode);
        return builder.buildFuture();
    }
    private static int mode(CommandContext<CommandSourceStack> c) {
        return applyMode(c, StringArgumentType.getString(c, "mode"));
    }
    private static int style(CommandContext<CommandSourceStack> c) {
        return applyMode(c, StringArgumentType.getString(c, "style"));
    }
    private static int applyMode(CommandContext<CommandSourceStack> c, String requested) {
        if (!(c.getSource().getEntity() instanceof ServerPlayer p)) return 0;
        String s = requested.toLowerCase(java.util.Locale.ROOT);
        if (!List.of("auto", "sword", "axe", "mace", "crystal", "anchor", "spear").contains(s)) {
            p.sendSystemMessage(Component.literal("Modes: auto, sword, axe, mace, crystal, anchor, spear."));
            return 0;
        }
        List<Ht1CombatBot> bots = owned(p);
        if (bots.isEmpty()) {
            p.sendSystemMessage(Component.literal("No HT1 fighter found. Summon one with /ht1 summon."));
            return 0;
        }
        bots.forEach(b -> b.setStyle(s));
        p.sendSystemMessage(Component.literal("RIFT mode set to " + s
                + ". He will use only that combat mode. Use /ht1 mode auto for unrestricted adaptive PvP."));
        return Command.SINGLE_SUCCESS;
    }
    private static int status(CommandContext<CommandSourceStack> c) {
        if (!(c.getSource().getEntity() instanceof ServerPlayer p)) return 0;
        List<Ht1CombatBot> bots = owned(p);
        p.sendSystemMessage(Component.literal(bots.isEmpty() ? "No HT1 fighter summoned." :
                "HT1 Fighter alive. Mode: " + bots.get(0).getStyle() + ". Health: " + Math.ceil(bots.get(0).getHealth()) + "/20."));
        return Command.SINGLE_SUCCESS;
    }
    private static int dismiss(CommandContext<CommandSourceStack> c) {
        if (!(c.getSource().getEntity() instanceof ServerPlayer p)) return 0;
        List<Ht1CombatBot> bots = owned(p);
        bots.forEach(Ht1CombatBot::discard);
        p.sendSystemMessage(Component.literal(bots.isEmpty() ? "No HT1 fighter was summoned." : "HT1 Fighter dismissed."));
        return bots.isEmpty() ? 0 : Command.SINGLE_SUCCESS;
    }
}
