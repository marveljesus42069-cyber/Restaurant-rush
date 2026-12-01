package dev.mythlings.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;

/** Player-proportioned 3D model used by the companion and RIFT. */
public final class ChatGptCompanionModel extends HumanoidModel<MythlingRenderState> {
    public ChatGptCompanionModel(ModelPart root) {
        super(root);
    }

    @Override
    public void setupAnim(MythlingRenderState state) {
        super.setupAnim(state);
        float swing = state.walkAnimationPos * 0.6662F;
        float amount = Math.min(1.0F, state.walkAnimationSpeed);
        rightArm.xRot = (float)Math.cos(swing + Math.PI) * 1.4F * amount - state.attackTime * 1.15F;
        leftArm.xRot = (float)Math.cos(swing) * 1.4F * amount;
        rightLeg.xRot = (float)Math.cos(swing) * 1.4F * amount;
        leftLeg.xRot = (float)Math.cos(swing + Math.PI) * 1.4F * amount;
        body.yRot = 0.0F;
        rightArm.yRot = 0.0F;
        leftArm.yRot = 0.0F;
        rightArm.zRot = 0.05F;
        leftArm.zRot = -0.05F;
    }
}
