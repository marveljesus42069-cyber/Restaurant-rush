package dev.mythlings.client;

import dev.mythlings.entity.Ht1CombatBot;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.resources.Identifier;

public final class Ht1CombatBotRenderer extends MobRenderer<Ht1CombatBot, MythlingRenderState, ChatGptCompanionModel> {
    private final net.minecraft.client.renderer.item.ItemModelResolver itemModelResolver;
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("mythlings_chatgpt_bots", "textures/entity/ht1.png");

    public Ht1CombatBotRenderer(EntityRendererProvider.Context context) {
        super(context, new ChatGptCompanionModel(context.bakeLayer(ModelLayers.PLAYER)), 0.45F);
        this.itemModelResolver = context.getItemModelResolver();
        addLayer(new ItemInHandLayer<>(this));
        addLayer(new HumanoidArmorLayer<>(
                this,
                ArmorModelSet.bake(ModelLayers.PLAYER_ARMOR, context.getModelSet(), HumanoidModel::new),
                context.getEquipmentRenderer()
        ));
    }

    @Override public MythlingRenderState createRenderState() { return new MythlingRenderState(); }

    @Override
    public void extractRenderState(Ht1CombatBot entity, MythlingRenderState state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        ArmedEntityRenderState.extractArmedEntityRenderState(entity, state, itemModelResolver, partialTick);
        state.headEquipment = entity.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD);
        state.chestEquipment = entity.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
        state.legsEquipment = entity.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS);
        state.feetEquipment = entity.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET);
    }

    @Override public Identifier getTextureLocation(MythlingRenderState state) { return TEXTURE; }
}
