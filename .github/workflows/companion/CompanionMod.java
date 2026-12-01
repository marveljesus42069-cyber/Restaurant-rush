package dev.mythlings.companion;

import dev.mythlings.entity.ChatGptCompanion;
import dev.mythlings.entity.CompanionRespawns;
import dev.mythlings.entity.Ht1CombatBot;
import dev.mythlings.world.ChatGptCommand;
import dev.mythlings.world.Ht1Command;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class CompanionMod implements ModInitializer {
    public static final String MOD_ID = "mythlings_chatgpt_bots";
    public static EntityType<ChatGptCompanion> CHATGPT_COMPANION;
    public static EntityType<Ht1CombatBot> HT1_COMBAT_BOT;

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitialize() {
        ResourceKey<EntityType<?>> companionKey = ResourceKey.create(Registries.ENTITY_TYPE, id("chatgpt_companion"));
        CHATGPT_COMPANION = net.minecraft.core.Registry.register(BuiltInRegistries.ENTITY_TYPE, companionKey,
                EntityType.Builder.of(ChatGptCompanion::new, MobCategory.CREATURE)
                        .sized(0.6f, 1.8f).clientTrackingRange(10).updateInterval(2).build(companionKey));
        FabricDefaultAttributeRegistry.register(CHATGPT_COMPANION, ChatGptCompanion.createCompanionAttributes());

        ResourceKey<EntityType<?>> ht1Key = ResourceKey.create(Registries.ENTITY_TYPE, id("ht1_combat_bot"));
        HT1_COMBAT_BOT = net.minecraft.core.Registry.register(BuiltInRegistries.ENTITY_TYPE, ht1Key,
                EntityType.Builder.of(Ht1CombatBot::new, MobCategory.CREATURE)
                        .sized(0.6f, 1.8f).clientTrackingRange(10).updateInterval(2).build(ht1Key));
        FabricDefaultAttributeRegistry.register(HT1_COMBAT_BOT, Ht1CombatBot.createAttributes());

        CompanionRespawns.register();
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(entity instanceof ChatGptCompanion companion) || companion.tryUseTotem(amount));
        ChatGptCommand.register();
        Ht1Command.register();
    }
}