package dev.mythlings.client;

import dev.mythlings.entity.ChatGptCompanion;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.client.model.geom.ModelLayers;

public final class ChatGptCompanionRenderer extends MobRenderer<ChatGptCompanion, MythlingRenderState, ChatGptCompanionModel> {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("mythlings_chatgpt_bots", "textures/entity/chatgpt.png");

    public ChatGptCompanionRenderer(EntityRendererProvider.Context context) {
        super(context, new ChatGptCompanionModel(context.bakeLayer(ModelLayers.PLAYER)), 0.45F);
    }

    @Override public MythlingRenderState createRenderState() { return new MythlingRenderState(); }

    @Override
    public void extractRenderState(ChatGptCompanion entity, MythlingRenderState state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
    }

    @Override public Identifier getTextureLocation(MythlingRenderState state) { return TEXTURE; }
}