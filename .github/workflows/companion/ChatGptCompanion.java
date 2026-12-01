package dev.mythlings.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public class ChatGptCompanion extends PathfinderMob {
    private UUID ownerUuid;
    private boolean following = true;
    private boolean exploring;
    private boolean guarding;
    private int foodLevel = 20;
    private int foodTick;
    private boolean respawnQueued;
    private int decisionCooldown;
    private int retreatTicks;

    public ChatGptCompanion(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPathfindingMalus(PathType.LAVA, 16.0F);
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
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 30.0)
                .add(Attributes.MOVEMENT_SPEED, 0.30)
                .add(Attributes.ATTACK_DAMAGE, 5.0)
                .add(Attributes.FOLLOW_RANGE, 40.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.15);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.25, true));
        goalSelector.addGoal(4, new FollowOwnerGoal());
        goalSelector.addGoal(4, new GuardOwnerGoal());
        goalSelector.addGoal(6, new ExploreGoal());
        goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 12.0F));
        goalSelector.addGoal(8, new RandomLookAroundGoal(this));
        targetSelector.addGoal(0, new HurtByTargetGoal(this));
        targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Monster.class, true));
    }

    public void setOwnerUuid(UUID owner) { ownerUuid = owner; }
    public UUID getOwnerUuid() { return ownerUuid; }
    public void setFollowing(boolean value) { following = value; if (value) { exploring = false; guarding = false; } if (!value) getNavigation().stop(); }
    public boolean isFollowing() { return following; }
    public void setExploring(boolean value) { exploring = value; if (value) { following = false; guarding = false; getNavigation().stop(); } }
    public boolean isExploring() { return exploring; }
    public void setGuarding(boolean value) { guarding = value; if (value) { following = false; exploring = false; getNavigation().stop(); } }
    public boolean isGuarding() { return guarding; }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide() || !isAlive()) return;
        if (++foodTick >= 1200) { foodTick = 0; foodLevel = Math.max(0, foodLevel - 1); }
        if ((foodLevel <= 12 || getHealth() <= getMaxHealth() * 0.45F) && tickCount % 30 == 0) {
            ItemStack food = getOffhandItem();
            if (food.is(Items.COOKED_BEEF) || food.is(Items.BREAD) || food.is(Items.COOKED_PORKCHOP)) {
                food.shrink(1);
                foodLevel = Math.min(20, foodLevel + 8);
                heal(4.0F);
                playSound(SoundEvents.GENERIC_EAT.value(), 0.8F, 1.0F);
            }
        }
        ServerPlayer owner = ownerUuid == null ? null : ((ServerLevel) level()).getServer().getPlayerList().getPlayer(ownerUuid);
        if (owner != null && owner.level() == level()) {
            if (++decisionCooldown >= 10) {
                decisionCooldown = 0;
                Monster threat = level().getEntitiesOfClass(Monster.class, getBoundingBox().inflate(16.0),
                        mob -> mob.isAlive() && mob.getTarget() == owner).stream().findFirst().orElse(null);
                if (threat != null && getTarget() != threat) {
                    setTarget(threat);
                    retreatTicks = 0;
                }
                if (getHealth() <= getMaxHealth() * 0.25F && threat == null) {
                    retreatTicks = 60;
                    setTarget(null);
                    getNavigation().moveTo(owner, 1.35);
                } else if (retreatTicks > 0) {
                    retreatTicks--;
                    setTarget(null);
                    getNavigation().moveTo(owner, 1.25);
                }
            }
        }
        if (owner != null && owner.level() == level() && exploring && distanceTo(owner) > 14.0) {
            getNavigation().moveTo(owner, 1.15);
        }
        if (owner != null && owner.level() == level() && following) {
            double distance = distanceTo(owner);
            setSprinting(owner.isSprinting() || distance > 9.0);
            if (distance > 28.0 && tickCount % 40 == 0) {
                BlockPos safe = owner.blockPosition().relative(owner.getDirection().getOpposite(), 2);
                if (level().getBlockState(safe).isAir() && level().getBlockState(safe.above()).isAir()
                        && level().getBlockState(safe.below()).isSolid()
                        && !level().getBlockState(safe).is(net.minecraft.world.level.block.Blocks.LAVA)) {
                    teleportTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5);
                }
            }
        }
        if (isOnFire() && tickCount % 10 == 0) {
            setTarget(null);
            if (owner != null && owner.level() == level()) getNavigation().moveTo(owner, 1.5);
        }
    }

    @Override
    public void die(DamageSource source) {
        if (!respawnQueued && ownerUuid != null && !level().isClientSide()) {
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
        output.putBoolean("ChatGptExploring", exploring);
        output.putBoolean("ChatGptGuarding", guarding);
        output.putInt("ChatGptFood", foodLevel);
        output.putInt("ChatGptFoodTick", foodTick);
    }

    @Override
    protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        ownerUuid = input.read("ChatGptOwner", UUIDUtil.CODEC).orElse(null);
        following = input.getBooleanOr("ChatGptFollowing", true);
        exploring = input.getBooleanOr("ChatGptExploring", false);
        guarding = input.getBooleanOr("ChatGptGuarding", false);
        foodLevel = input.getIntOr("ChatGptFood", 20);
        foodTick = input.getIntOr("ChatGptFoodTick", 0);
    }

    private final class GuardOwnerGoal extends net.minecraft.world.entity.ai.goal.Goal {
        private ServerPlayer owner;
        GuardOwnerGoal() { setFlags(java.util.EnumSet.of(Flag.MOVE)); }
        @Override public boolean canUse() {
            if (!guarding || ownerUuid == null || getTarget() != null || !(level() instanceof ServerLevel server)) return false;
            owner = server.getServer().getPlayerList().getPlayer(ownerUuid);
            return owner != null && owner.level() == level() && distanceTo(owner) > 4.0;
        }
        @Override public boolean canContinueToUse() {
            return guarding && owner != null && owner.isAlive() && owner.level() == level()
                    && getTarget() == null && distanceTo(owner) > 3.5;
        }
        @Override public void tick() {
            if (owner != null) getNavigation().moveTo(owner, 1.2);
        }
        @Override public void stop() { getNavigation().stop(); owner = null; }
    }

    private final class ExploreGoal extends WaterAvoidingRandomStrollGoal {
        ExploreGoal() { super(ChatGptCompanion.this, 0.9); }
        @Override public boolean canUse() {
            if (!exploring || following || getTarget() != null || ownerUuid == null
                    || !(level() instanceof ServerLevel server)) return false;
            ServerPlayer owner = server.getServer().getPlayerList().getPlayer(ownerUuid);
            return owner != null && owner.level() == level() && distanceTo(owner) <= 14.0
                    && super.canUse();
        }
        @Override public boolean canContinueToUse() {
            return exploring && !following && getTarget() == null && super.canContinueToUse();
        }
    }

    private final class FollowOwnerGoal extends net.minecraft.world.entity.ai.goal.Goal {
        private ServerPlayer owner;
        FollowOwnerGoal() { setFlags(java.util.EnumSet.of(Flag.MOVE)); }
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
            if (owner != null) getNavigation().moveTo(owner, owner.isSprinting() || distanceTo(owner) > 10.0 ? 1.55 : 1.15);
        }
        @Override public void stop() { getNavigation().stop(); owner = null; }
    }
}