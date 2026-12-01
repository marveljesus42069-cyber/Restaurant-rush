package dev.mythlings.companion;

import dev.mythlings.client.ChatGptCompanionRenderer;
import dev.mythlings.client.Ht1CombatBotRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;

public final class CompanionClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(CompanionMod.CHATGPT_COMPANION, ChatGptCompanionRenderer::new);
        EntityRendererRegistry.register(CompanionMod.HT1_COMBAT_BOT, Ht1CombatBotRenderer::new);
    }
}