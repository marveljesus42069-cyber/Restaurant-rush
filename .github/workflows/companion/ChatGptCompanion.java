package dev.mythlings.entity;

import dev.mythlings.Mythlings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * ChatGPT's survival companion. Uses vanilla navigation and combat goals,
 * but has a player owner, hunger/food, equipment and a survival respawn.
 */
public class ChatGptCompanion extends Zombie {
    private UUID ownerUuid;
    private boolean following = true;
    private int foodLevel = 20;
    private int foodTick;
    private boolean respawnQueued;

    public ChatGptCompanion(EntityType<? extends Zombie> type, Level level) {
        super(type, level);
        setBaby(false);
        setCanPickUpLoot(true);
        setPathfindingMalus(PathType.LAVA, 16.0F);
        setPathfindingMalus(PathType.DAMAGE_FIRE, 12.0F);
        setPathfindingMalus(PathType.DANGER_FIRE, 8.0F);
        setPathfindingMalus(PathType.DAMAGE_OTHER, 8.0F);
        setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.COOKED_BEEF, 16));
        setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        setCustomName(net.minecraft.network.chat.Component.literal("ChatGPT"));
        setCustomNameVisible(true);
        setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createCompanionAttributes() {
        return Zombie.createAttributes()
                .add(Attributes.MAX_HEALTH, 30.0)
                .add(Attributes.MOVEMENT_SPEED, 0.30)
                .add(Attributes.ATTACK_DAMAGE, 5.0)
                .add(Attributes.FOLLOW_RANGE, 40.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.15);
    }

    @Override
    protected void registerGoals() {
        // Deliberately do not install the normal zombie target-player goals.
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.25, true));
        goalSelector.addGoal(4, new FollowOwnerGoal(this));
        goalSelector.addGoal(6, new WaterAvoidingRandomStrollGoal(this, 0.9));
        goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 12.0F));
        goalSelector.addGoal(8, new RandomLookAroundGoal(this));
        targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Monster.class, 10, true, false,
                target -> target != this && !(target instanceof ChatGptCompanion)));
    }

    public void setOwnerUuid(UUID owner) { this.ownerUuid = owner; }
    public UUID getOwnerUuid() { return ownerUuid; }
    public void setFollowing(boolean value) { following = value; if (!value) getNavigation().stop(); }
    public boolean isFollowing() { return following; }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide() || !isAlive()) return;

        if (++foodTick >= 1200) {
            foodTick = 0;
            foodLevel = Math.max(0, foodLevel - 1);
        }
        // Eat actual food from the offhand when hungry. Food restores health as well.
        if (foodLevel <= 12 && tickCount % 30 == 0) {
            ItemStack food = getOffhandItem();
            if (food.is(Items.COOKED_BEEF) || food.is(Items.BREAD) || food.is(Items.COOKED_PORKCHOP)) {
                food.shrink(1);
                foodLevel = Math.min(20, foodLevel + 8);
                heal(4.0F);
                playSound(SoundEvents.GENERIC_EAT, 0.8F, 1.0F);
            }
        }

        ServerPlayer owner = ownerUuid == null ? null : ((ServerLevel) level()).getServer().getPlayerList().getPlayer(ownerUuid);
        if (owner != null && owner.level() == level() && following) {
            double distance = distanceTo(owner);
            setSprinting(owner.isSprinting() || distance > 9.0);
            if (distance > 28.0 && tickCount % 40 == 0) {
                // Catch up only when very far behind, and only at a safe, empty spot.
                BlockPos safe = owner.blockPosition().relative(owner.getDirection().getOpposite(), 2);
                if (level().getBlockState(safe).isAir() && level().getBlockState(safe.above()).isAir()
                        && level().getBlockState(safe.below()).isSolid()
                        && !level().getBlockState(safe).getFluidState().isLava()) {
                    teleportTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5);
                }
            }
        }

        // If fire catches the companion, it prioritizes water rather than continuing to fight.
        if (isOnFire() && tickCount % 10 == 0) setTarget(null);
    }

    @Override
    public void die(DamageSource source) {
        boolean shouldRespawn = !respawnQueued && ownerUuid != null && !level().isClientSide;
        if (shouldRespawn) {
            respawnQueued = true;
            CompanionRespawns.queue(ownerUuid, level().dimension(), position());
        }
        super.die(source);
    }

    @Override
    protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
        super.addAdditionalSaveData(output);
        if (ownerUuid != null) output.store("ChatGptOwner", UUIDUtil.CODEC, ownerUuid);
        output.putBoolean("ChatGptFollowing", following);
        output.putInt("ChatGptFood", foodLevel);
        output.putInt("ChatGptFoodTick", foodTick);
    }

    @Override
    protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        ownerUuid = input.read("ChatGptOwner", UUIDUtil.CODEC).orElse(null);
        following = input.getBooleanOr("ChatGptFollowing", true);
        foodLevel = input.getIntOr("ChatGptFood", 20);
        foodTick = input.getIntOr("ChatGptFoodTick", 0);
    }

    private final class FollowOwnerGoal extends net.minecraft.world.entity.ai.goal.Goal {
        private ServerPlayer owner;
        FollowOwnerGoal(Mob mob) { setFlags(java.util.EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (!following || ownerUuid == null || getTarget() != null || !(level() instanceof ServerLevel server)) return false;
            owner = server.getServer().getPlayerList().getPlayer(ownerUuid);
            return owner != null && owner.level() == level() && distanceTo(owner) > 3.0;
        }
        @Override public boolean canContinueToUse() {
            return following && owner != null && owner.isAlive() && owner.level() == level()
                    && getTarget() == null && distanceTo(owner) > 2.5;
        }
        @Override public void tick() {
            if (owner == null) return;
            double d = distanceTo(owner);
            getNavigation().moveTo(owner, owner.isSprinting() || d > 10.0 ? 1.55 : 1.15);
        }
        @Override public void stop() { getNavigation().stop(); owner = null; }
    }
}