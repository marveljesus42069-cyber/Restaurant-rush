package dev.mythlings.client;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.world.entity.HumanoidArm;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.geom.PartPose;

/** Simple player-proportioned body for the ChatGPT survival companion. */
public final class ChatGptCompanionModel extends EntityModel<MythlingRenderState> implements ArmedModel<MythlingRenderState> {
    private final ModelPart head, body, rightArm, leftArm, rightLeg, leftLeg;

    public ChatGptCompanionModel(ModelPart root) {
        super(root);
        head = root.getChild("head");
        body = root.getChild("body");
        rightArm = root.getChild("right_arm");
        leftArm = root.getChild("left_arm");
        rightLeg = root.getChild("right_leg");
        leftLeg = root.getChild("left_leg");
    }

    public static LayerDefinition createLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild("head", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-4, -8, -4, 8, 8, 8), PartPose.ZERO);
        root.addOrReplaceChild("body", CubeListBuilder.create().texOffs(16, 16)
                .addBox(-4, 0, -2, 8, 12, 4), PartPose.ZERO);
        root.addOrReplaceChild("right_arm", CubeListBuilder.create().texOffs(40, 16)
                .addBox(-3, -2, -2, 4, 12, 4), PartPose.offset(-5, 2, 0));
        root.addOrReplaceChild("left_arm", CubeListBuilder.create().texOffs(40, 16).mirror()
                .addBox(-1, -2, -2, 4, 12, 4), PartPose.offset(5, 2, 0));
        root.addOrReplaceChild("right_leg", CubeListBuilder.create().texOffs(0, 16)
                .addBox(-2, 0, -2, 4, 12, 4), PartPose.offset(-1.9F, 12, 0));
        root.addOrReplaceChild("left_leg", CubeListBuilder.create().texOffs(0, 16).mirror()
                .addBox(-2, 0, -2, 4, 12, 4), PartPose.offset(1.9F, 12, 0));
        return LayerDefinition.create(mesh, 64, 64);
    }

    @Override
    public void translateToHand(MythlingRenderState state, HumanoidArm arm, PoseStack poseStack) {
        (arm == HumanoidArm.RIGHT ? rightArm : leftArm).translateAndRotate(poseStack);
    }

    @Override
    public void setupAnim(MythlingRenderState state) {
        head.yRot = state.yRot * ((float)Math.PI / 180F);
        head.xRot = state.xRot * ((float)Math.PI / 180F);
        float swing = state.walkAnimationPos * 0.6662F;
        float amount = Math.min(1.0F, state.walkAnimationSpeed);
        rightArm.xRot = (float)Math.cos(swing + Math.PI) * 1.4F * amount - state.attackTime * 1.15F;
        leftArm.xRot = (float)Math.cos(swing) * 1.4F * amount;
        rightLeg.xRot = (float)Math.cos(swing) * 1.4F * amount;
        leftLeg.xRot = (float)Math.cos(swing + Math.PI) * 1.4F * amount;
        body.yRot = 0;
        rightArm.yRot = 0; leftArm.yRot = 0;
        rightArm.zRot = 0.05F; leftArm.zRot = -0.05F;
    }
}