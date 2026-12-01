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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import dev.mythlings.item.ModItems;
import dev.mythlings.item.OrbItem;
import dev.mythlings.item.MythliteGear;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public class ChatGptCompanion extends PathfinderMob {
    private UUID ownerUuid;
    private boolean following = false;
    private boolean exploring;
    private boolean guarding;
    private boolean independent = true;
    private int foodLevel = 20;
    private int foodTick;
    private boolean respawnQueued;
    private int decisionCooldown;
    private int retreatTicks;
    private int catchCooldown;
    private int gearCooldown;
    private int glideTicks;
    private int chatCooldown;
    private int resourcesCollected;

    public ChatGptCompanion(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPathfindingMalus(PathType.LAVA, 24.0F);
        setCanPickUpLoot(true);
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
                .add(Attributes.MAX_HEALTH, 50.0)
                .add(Attributes.MOVEMENT_SPEED, 0.40)
                .add(Attributes.ATTACK_DAMAGE, 10.0)
                .add(Attributes.ARMOR, 8.0)
                .add(Attributes.ARMOR_TOUGHNESS, 4.0)
                .add(Attributes.FOLLOW_RANGE, 48.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.25);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new TacticalMeleeAttackGoal());
        goalSelector.addGoal(4, new FollowOwnerGoal());
        goalSelector.addGoal(4, new GuardOwnerGoal());
        goalSelector.addGoal(6, new ExploreGoal());
        goalSelector.addGoal(6, new IndependentGoal());
        goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 12.0F));
        goalSelector.addGoal(8, new RandomLookAroundGoal(this));
        targetSelector.addGoal(0, new HurtByTargetGoal(this));
        targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Monster.class, true));
    }


    /**
     * Aggressive melee controller: closes distance quickly, sprints into fights,
     * jumps to reach elevated targets, and strafes while trading hits so it is
     * harder for enemies to land repeated attacks.
     */
    private final class TacticalMeleeAttackGoal extends MeleeAttackGoal {
        private float strafeDirection = 1.0F;
        private int nextDecision;
        private int movementTicks;
        private int sprintResetTicks;
        private int combatPhase;

        TacticalMeleeAttackGoal() {
            super(ChatGptCompanion.this, 1.45, true);
        }

        @Override
        public void tick() {
            super.tick();
            LivingEntity enemy = getTarget();
            if (enemy == null || !enemy.isAlive()) {
                setSprinting(false);
                return;
            }

            double distance = distanceToSqr(enemy);
            lookControl.setLookAt(enemy, 30.0F, 30.0F);

            boolean maceStyle = getMainHandItem().is(Items.MACE);
            boolean axeStyle = getMainHandItem().is(Items.NETHERITE_AXE)
                    || getMainHandItem().is(Items.DIAMOND_AXE) || getMainHandItem().is(Items.IRON_AXE);
            boolean swordStyle = !maceStyle && !axeStyle;
            boolean shieldEnemy = enemy.isBlocking();
            boolean pressured = getHealth() < getMaxHealth() * 0.45F;

            // Mode-inspired decisions: sword play emphasizes spacing and combo movement,
            // axe play closes deliberately to punish shields, and mace play seeks height.
            // Each decision lasts a different random interval so it cannot loop like a script.
            if (--nextDecision <= 0) {
                nextDecision = 5 + getRandom().nextInt(13);
                if (maceStyle) {
                    combatPhase = getRandom().nextInt(5) == 0 ? 2 : getRandom().nextInt(6);
                } else if (axeStyle && shieldEnemy) {
                    combatPhase = getRandom().nextInt(4) == 0 ? 1 : 0;
                } else if (swordStyle) {
                    combatPhase = getRandom().nextInt(3) + 1;
                } else {
                    combatPhase = getRandom().nextInt(6);
                }
                if (getRandom().nextInt(4) == 0) strafeDirection = -strafeDirection;
                movementTicks = 4 + getRandom().nextInt(15);
                if (pressured && getRandom().nextInt(3) == 0) {
                    combatPhase = 2;
                    sprintResetTicks = 2 + getRandom().nextInt(4);
                } else if (distance > 3.5 && distance < 196.0 && getRandom().nextInt(4) != 0) {
                    setSprinting(true);
                    sprintResetTicks = 0;
                } else if (getRandom().nextInt(3) == 0) {
                    setSprinting(false);
                    sprintResetTicks = 2 + getRandom().nextInt(3);
                }
            }

            // Vary sprint timing to create occasional sprint-reset hits and avoid a
            // perfectly repeating approach pattern.
            if (sprintResetTicks > 0) {
                sprintResetTicks--;
                setSprinting(false);
            } else if (distance > 3.5 && distance < 196.0 && movementTicks > 0) {
                setSprinting(true);
            }

            if (distance > 9.0 && getRandom().nextInt(8) == 0) {
                double chaseSpeed = axeStyle && shieldEnemy ? 1.7 : 1.3 + getRandom().nextDouble() * 0.6;
                getNavigation().moveTo(enemy, chaseSpeed);
            }

            // Change between direct pressure, circling, short retreats and diagonal
            // approaches. The timing and direction are intentionally non-periodic.
            if (movementTicks > 0 && distance > 2.5 && distance < 64.0) {
                movementTicks--;
                float forward = switch (combatPhase) {
                    case 0 -> axeStyle && shieldEnemy ? 1.0F : 0.85F;
                    case 1 -> 0.25F;
                    case 2 -> pressured ? -0.45F : -0.25F;
                    case 3 -> swordStyle ? 0.55F : 0.65F;
                    case 4 -> 0.05F;
                    default -> 0.75F;
                };
                float side = switch (combatPhase) {
                    case 0 -> strafeDirection * (axeStyle ? 0.15F : 0.35F);
                    case 1, 3 -> strafeDirection * (swordStyle ? 1.05F : 0.85F);
                    case 2 -> -strafeDirection * 0.9F;
                    case 4 -> strafeDirection * 1.15F;
                    default -> -strafeDirection * 0.45F;
                };
                getMoveControl().strafe(forward, side);
            }

            // Jump timing is randomized; mace users seek height, while other kits
            // mix grounded pressure with occasional jumps instead of bunny-hopping.
            if (onGround() && distance < (maceStyle ? 64.0 : 25.0)
                    && (enemy.getY() > getY() + 0.6
                    || (getRandom().nextInt(maceStyle ? 5 : 13) == 0 && distance < 16.0))) {
                jumpControl.jump();
            }
        }

        @Override
        public void stop() {
            super.stop();
            setSprinting(false);
        }
    }

    public void setOwnerUuid(UUID owner) { ownerUuid = owner; }
    public UUID getOwnerUuid() { return ownerUuid; }
    public void setFollowing(boolean value) { if (value) independent = false; following = value; if (value) { exploring = false; guarding = false; } if (!value) getNavigation().stop(); }
    public boolean isFollowing() { return following; }
    public void setExploring(boolean value) { if (value) independent = false; exploring = value; if (value) { following = false; guarding = false; getNavigation().stop(); } }
    public boolean isExploring() { return exploring; }
    public void setGuarding(boolean value) { if (value) independent = false; guarding = value; if (value) { following = false; exploring = false; getNavigation().stop(); } }
    public boolean isGuarding() { return guarding; }
    public void setIndependent() { independent = true; following = false; exploring = false; guarding = false; getNavigation().stop(); }
    public boolean isIndependent() { return independent; }
    public ServerPlayer getOwnerPlayer() {
        return ownerUuid == null || !(level() instanceof ServerLevel server) ? null
                : server.getServer().getPlayerList().getPlayer(ownerUuid);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide() || !isAlive()) return;
        if (++foodTick >= 1200) { foodTick = 0; foodLevel = Math.max(0, foodLevel - 1); }
        if (tickCount % 2 == 0) dodgeIncomingProjectile();
        ServerPlayer owner = getOwnerPlayer();
        if (chatCooldown > 0) chatCooldown--;
        if (owner != null && owner.level() == level() && tickCount % 20 == 0) {
            if (getHealth() <= getMaxHealth() * 0.4F && chatCooldown == 0) {
                tellOwner(owner, "I'm getting hurt. I need a moment to recover.");
            }
            if (foodLevel <= 5 && chatCooldown == 0) {
                tellOwner(owner, "I'm getting hungry. If you have food, keep some in your inventory.");
            }
            if (independent && getTarget() == null && !following && !exploring && !guarding
                    && distanceTo(owner) <= 18.0 && getNavigation().isDone()) {
                scavengeNearbyResources(owner);
            }
        }
        if ((foodLevel <= 12 || getHealth() <= getMaxHealth() * 0.45F) && tickCount % 30 == 0) {
            eatNearbyFood();
        }
        tickMythliteGlide();
        if (owner != null && owner.level() == level()) {
            if (++gearCooldown >= 40) { gearCooldown = 0; upgradeEquipment(owner); }
            if (catchCooldown > 0) catchCooldown--;
            else if (getTarget() == null) tryCatchNearbyMythling((ServerLevel) level(), owner);
        }
        if (owner != null && owner.level() == level()) {
            if (++decisionCooldown >= 10) {
                decisionCooldown = 0;
                Monster threat = level().getEntitiesOfClass(Monster.class, getBoundingBox().inflate(20.0),
                        mob -> mob.isAlive() && (mob.getTarget() == owner || mob.getTarget() == this))
                        .stream().min(java.util.Comparator.comparingDouble(m -> m.distanceToSqr(owner))).orElse(null);
                if (getHealth() <= getMaxHealth() * 0.30F) {
                    retreatTicks = Math.max(retreatTicks, 60);
                    setTarget(null);
                    getNavigation().moveTo(owner, 1.45);
                } else if (retreatTicks > 0) {
                    retreatTicks--;
                    setTarget(null);
                    getNavigation().moveTo(owner, 1.3);
                } else if (threat != null) {
                    setTarget(threat);
                }
            }
        }
        if (owner != null && owner.level() == level() && independent && distanceTo(owner) > 18.0) {
            getNavigation().moveTo(owner, 1.15);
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
        if ((isOnFire() || isInLava()) && tickCount % 10 == 0) {
            setTarget(null);
            retreatTicks = Math.max(retreatTicks, 40);
            BlockPos water = findNearbyWater();
            if (water != null) getNavigation().moveTo(water.getX() + 0.5, water.getY(), water.getZ() + 0.5, 1.6);
            else if (owner != null && owner.level() == level() && !isInLava()) getNavigation().moveTo(owner, 1.5);
        }
    }


    private void tellOwner(ServerPlayer owner, String message) {
        if (owner == null || chatCooldown > 0) return;
        owner.sendSystemMessage(net.minecraft.network.chat.Component.literal("<ChatGPT> " + message));
        chatCooldown = 400;
    }

    /**
     * Offline scavenging: collect useful resource drops nearby and return them
     * directly to the owner's inventory. It never mines blocks or takes items
     * out of the owner's inventory.
     */
    private void scavengeNearbyResources(ServerPlayer owner) {
        if (!(level() instanceof ServerLevel server)) return;
        ItemEntity drop = server.getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(12.0),
                item -> item.isAlive() && isUsefulResource(item.getItem()))
                .stream().min(java.util.Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
        if (drop == null) return;
        if (distanceToSqr(drop) <= 2.25) {
            ItemStack recovered = drop.getItem().copy();
            if (owner.getInventory().add(recovered)) {
                drop.discard();
                resourcesCollected += recovered.getCount();
                tellOwner(owner, "I picked up " + recovered.getCount() + " " +
                        recovered.getHoverName().getString() + " for you. Total resources recovered: " + resourcesCollected + ".");
            }
        } else {
            getNavigation().moveTo(drop, 1.05);
        }
    }

    private boolean isUsefulResource(ItemStack stack) {
        return stack.is(Items.OAK_LOG) || stack.is(Items.SPRUCE_LOG) || stack.is(Items.BIRCH_LOG)
                || stack.is(Items.JUNGLE_LOG) || stack.is(Items.ACACIA_LOG) || stack.is(Items.DARK_OAK_LOG)
                || stack.is(Items.MANGROVE_LOG) || stack.is(Items.CHERRY_LOG) || stack.is(Items.PALE_OAK_LOG)
                || stack.is(Items.COBBLESTONE) || stack.is(Items.STONE) || stack.is(Items.DEEPSLATE)
                || stack.is(Items.COAL) || stack.is(Items.RAW_IRON) || stack.is(Items.RAW_GOLD)
                || stack.is(Items.RAW_COPPER) || stack.is(Items.IRON_INGOT) || stack.is(Items.GOLD_INGOT)
                || stack.is(Items.COPPER_INGOT) || stack.is(Items.DIAMOND) || stack.is(Items.EMERALD)
                || stack.is(Items.REDSTONE) || stack.is(Items.LAPIS_LAZULI) || stack.is(Items.STICK)
                || stack.is(Items.BREAD) || stack.is(Items.COOKED_BEEF) || stack.is(Items.BAKED_POTATO)
                || stack.is(Items.COOKED_PORKCHOP) || stack.is(Items.COOKED_MUTTON)
                || stack.is(Items.COOKED_CHICKEN) || stack.is(Items.COOKED_COD)
                || stack.is(Items.COOKED_SALMON) || stack.is(Items.COOKED_RABBIT)
                || stack.is(Items.GOLDEN_CARROT) || stack.is(Items.GOLDEN_APPLE)
                || stack.is(Items.APPLE) || stack.is(Items.CARROT) || stack.is(Items.POTATO);
    }

    private BlockPos findNearbyWater() {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        BlockPos origin = blockPosition();
        for (int dx = -8; dx <= 8; dx++) for (int dy = -4; dy <= 4; dy++) for (int dz = -8; dz <= 8; dz++) {
            BlockPos pos = origin.offset(dx, dy, dz);
            if (level().getBlockState(pos).getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                double distance = pos.distToCenterSqr(position());
                if (distance < bestDistance && level().getBlockState(pos.above()).isAir()) {
                    best = pos;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    /** The companion can feed itself from dropped food without taking the owner's supplies. */
    private void eatNearbyFood() {
        if (foodLevel > 12 || !(level() instanceof ServerLevel server)) return;
        ItemEntity food = server.getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(10.0),
                item -> item.isAlive() && isFoodItem(item.getItem()))
                .stream().min(java.util.Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
        if (food == null) return;
        if (distanceToSqr(food) <= 2.25) {
            ItemStack stack = food.getItem();
            stack.shrink(1);
            if (stack.isEmpty()) food.discard();
            foodLevel = Math.min(20, foodLevel + 8);
            heal(4.0F);
            playSound(SoundEvents.GENERIC_EAT.value(), 0.8F, 1.0F);
        } else {
            getNavigation().moveTo(food, 1.1);
        }
    }

    private boolean isFoodItem(ItemStack stack) {
        return stack.is(Items.COOKED_BEEF) || stack.is(Items.BREAD)
                || stack.is(Items.COOKED_PORKCHOP) || stack.is(Items.COOKED_MUTTON)
                || stack.is(Items.COOKED_CHICKEN) || stack.is(Items.BAKED_POTATO)
                || stack.is(Items.COOKED_COD) || stack.is(Items.COOKED_SALMON)
                || stack.is(Items.COOKED_RABBIT) || stack.is(Items.GOLDEN_CARROT)
                || stack.is(Items.GOLDEN_APPLE) || stack.is(Items.APPLE)
                || stack.is(Items.CARROT) || stack.is(Items.POTATO);
    }

    /** Dodge an arrow or other moving projectile when its predicted path is dangerous. */
    private void dodgeIncomingProjectile() {
        var incoming = level().getEntitiesOfClass(Projectile.class, getBoundingBox().inflate(8.0),
                projectile -> projectile.isAlive() && projectile.getOwner() != this
                        && projectile.getDeltaMovement().lengthSqr() > 0.04);
        for (Projectile projectile : incoming) {
            Vec3 relative = projectile.position().subtract(position());
            Vec3 velocity = projectile.getDeltaMovement();
            double time = Math.max(0.0, Math.min(1.25,
                    -relative.dot(velocity) / velocity.lengthSqr()));
            Vec3 closest = relative.add(velocity.scale(time));
            if (relative.lengthSqr() < 64.0 && closest.lengthSqr() < 2.25) {
                double cross = relative.x * velocity.z - relative.z * velocity.x;
                float side = cross >= 0.0 ? -1.0F : 1.0F;
                getMoveControl().strafe(-0.2F, side * 1.1F);
                if (onGround()) jumpControl.jump();
                return;
            }
        }
    }

    private void tickMythliteGlide() {
        if (onGround() || isInWater() || isInLava() || !getItemBySlot(EquipmentSlot.CHEST).is(MythliteGear.WINGS)
                || getDeltaMovement().y >= -0.02) {
            glideTicks = 0;
            return;
        }
        Vec3 motion = getDeltaMovement();
        double horizontal = Math.sqrt(motion.x * motion.x + motion.z * motion.z);
        double boost = horizontal < 0.35 ? 1.08 : 1.025;
        setDeltaMovement(motion.x * boost, Math.max(motion.y, -0.12), motion.z * boost);
        fallDistance = 0.0F;
        glideTicks++;
    }

    public boolean tryUseTotem(float incomingDamage) {
        ItemStack totem = getOffhandItem();
        if (!totem.is(Items.TOTEM_OF_UNDYING) || incomingDamage < getHealth()) return true;
        totem.shrink(1);
        setHealth(Math.max(1.0F, getMaxHealth() * 0.25F));
        setTarget(null);
        retreatTicks = 80;
        playSound(SoundEvents.TOTEM_USE, 1.0F, 1.0F);
        return false;
    }

    private void upgradeEquipment(ServerPlayer owner) {
        upgradeArmor(owner, EquipmentSlot.HEAD);
        upgradeArmor(owner, EquipmentSlot.CHEST);
        upgradeArmor(owner, EquipmentSlot.LEGS);
        upgradeArmor(owner, EquipmentSlot.FEET);
        LivingEntity opponent = getTarget();
        int currentWeapon = weaponScore(getMainHandItem(), opponent);
        for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
            ItemStack stack = owner.getInventory().getItem(i);
            if (weaponScore(stack, opponent) > currentWeapon) {
                ItemStack taken = owner.getInventory().removeItem(i, 1);
                ItemStack old = getMainHandItem();
                setItemSlot(EquipmentSlot.MAINHAND, taken);
                if (!old.isEmpty() && !owner.getInventory().add(old)) owner.drop(old, false);
                break;
            }
        }
        if (!getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
                if (owner.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) {
                    ItemStack taken = owner.getInventory().removeItem(i, 1);
                    ItemStack old = getOffhandItem();
                    setItemSlot(EquipmentSlot.OFFHAND, taken);
                    if (!old.isEmpty() && !owner.getInventory().add(old)) owner.drop(old, false);
                    break;
                }
            }
        }
    }

    private void upgradeArmor(ServerPlayer owner, EquipmentSlot slot) {
        int currentScore = armorScore(getItemBySlot(slot), slot);
        for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
            ItemStack stack = owner.getInventory().getItem(i);
            if (armorScore(stack, slot) > currentScore) {
                ItemStack taken = owner.getInventory().removeItem(i, 1);
                ItemStack old = getItemBySlot(slot);
                setItemSlot(slot, taken);
                if (!old.isEmpty() && !owner.getInventory().add(old)) owner.drop(old, false);
                return;
            }
        }
    }

    private int armorScore(ItemStack stack, EquipmentSlot slot) {
        if (stack.isEmpty()) return 0;
        var item = stack.getItem();
        if (slot == EquipmentSlot.HEAD) {
            if (item == MythliteGear.HELMET) return 10;
            if (item == Items.NETHERITE_HELMET) return 9;
            if (item == Items.DIAMOND_HELMET) return 8;
            if (item == Items.IRON_HELMET) return 7;
            if (item == Items.CHAINMAIL_HELMET) return 6;
            if (item == Items.GOLDEN_HELMET) return 5;
            if (item == Items.LEATHER_HELMET || item == Items.TURTLE_HELMET) return 4;
        } else if (slot == EquipmentSlot.CHEST) {
            if (item == MythliteGear.WINGS) return 11;
            if (item == MythliteGear.CHESTPLATE) return 10;
            if (item == Items.NETHERITE_CHESTPLATE) return 9;
            if (item == Items.DIAMOND_CHESTPLATE) return 8;
            if (item == Items.IRON_CHESTPLATE) return 7;
            if (item == Items.CHAINMAIL_CHESTPLATE) return 6;
            if (item == Items.GOLDEN_CHESTPLATE) return 5;
            if (item == Items.LEATHER_CHESTPLATE) return 4;
        } else if (slot == EquipmentSlot.LEGS) {
            if (item == MythliteGear.LEGGINGS) return 10;
            if (item == Items.NETHERITE_LEGGINGS) return 9;
            if (item == Items.DIAMOND_LEGGINGS) return 8;
            if (item == Items.IRON_LEGGINGS) return 7;
            if (item == Items.CHAINMAIL_LEGGINGS) return 6;
            if (item == Items.GOLDEN_LEGGINGS) return 5;
            if (item == Items.LEATHER_LEGGINGS) return 4;
        } else if (slot == EquipmentSlot.FEET) {
            if (item == MythliteGear.BOOTS) return 10;
            if (item == Items.NETHERITE_BOOTS) return 9;
            if (item == Items.DIAMOND_BOOTS) return 8;
            if (item == Items.IRON_BOOTS) return 7;
            if (item == Items.CHAINMAIL_BOOTS) return 6;
            if (item == Items.GOLDEN_BOOTS) return 5;
            if (item == Items.LEATHER_BOOTS) return 4;
        }
        return 0;
    }

    private int weaponScore(ItemStack stack, LivingEntity opponent) {
        boolean shieldPressure = opponent != null && opponent.isBlocking();
        // Axes become the preferred counter when an opponent is actively blocking.
        if (shieldPressure) {
            if (stack.is(Items.NETHERITE_AXE)) return 16;
            if (stack.is(Items.DIAMOND_AXE)) return 15;
            if (stack.is(Items.IRON_AXE)) return 14;
            if (stack.is(Items.MACE)) return 12;
            if (stack.is(Items.NETHERITE_SWORD)) return 11;
            if (stack.is(Items.DIAMOND_SWORD)) return 10;
            if (stack.is(Items.IRON_SWORD)) return 8;
            return 0;
        }
        // Outside shield pressure, favor high-damage mace/sword options.
        if (stack.is(Items.MACE)) return 13;
        if (stack.is(Items.NETHERITE_SWORD)) return 12;
        if (stack.is(Items.DIAMOND_SWORD)) return 11;
        if (stack.is(Items.NETHERITE_AXE)) return 10;
        if (stack.is(Items.DIAMOND_AXE)) return 9;
        if (stack.is(Items.IRON_SWORD)) return 8;
        if (stack.is(Items.IRON_AXE)) return 7;
        if (stack.is(Items.STONE_SWORD)) return 6;
        return 0;
    }

    private void tryCatchNearbyMythling(ServerLevel server, ServerPlayer owner) {
        dev.mythlings.entity.MythlingEntity wild = server.getEntitiesOfClass(dev.mythlings.entity.MythlingEntity.class,
                getBoundingBox().inflate(12.0), m -> m.isAlive() && m.getOwnerUuid() == null && !m.isCapturing())
                .stream().min(java.util.Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
        if (wild == null) return;
        for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
            ItemStack stack = owner.getInventory().getItem(i);
            if (!(stack.getItem() instanceof OrbItem)) continue;
            ItemStack orbStack = owner.getInventory().removeItem(i, 1);
            OrbProjectile projectile = new OrbProjectile(server, owner, orbStack);
            projectile.setPos(getX(), getY() + getBbHeight() * 0.65, getZ());
            Vec3 aim = new Vec3(wild.getX() - getX(), wild.getY() + wild.getBbHeight() * 0.45 - (getY() + getBbHeight() * 0.65),
                    wild.getZ() - getZ()).normalize();
            projectile.shoot(aim.x, aim.y, aim.z, 1.25F, 2.0F);
            server.addFreshEntity(projectile);
            catchCooldown = 100;
            return;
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
        output.putBoolean("ChatGptIndependent", independent);
        output.putInt("ChatGptFood", foodLevel);
        output.putInt("ChatGptFoodTick", foodTick);
        output.putInt("ChatGptResourcesCollected", resourcesCollected);
    }

    @Override
    protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        ownerUuid = input.read("ChatGptOwner", UUIDUtil.CODEC).orElse(null);
        following = input.getBooleanOr("ChatGptFollowing", false);
        exploring = input.getBooleanOr("ChatGptExploring", false);
        guarding = input.getBooleanOr("ChatGptGuarding", false);
        independent = input.getBooleanOr("ChatGptIndependent", true);
        foodLevel = input.getIntOr("ChatGptFood", 20);
        foodTick = input.getIntOr("ChatGptFoodTick", 0);
        resourcesCollected = input.getIntOr("ChatGptResourcesCollected", 0);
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

    private final class IndependentGoal extends WaterAvoidingRandomStrollGoal {
        IndependentGoal() { super(ChatGptCompanion.this, 0.9); }
        @Override public boolean canUse() {
            if (!independent || following || exploring || guarding || getTarget() != null || ownerUuid == null
                    || !(level() instanceof ServerLevel server)) return false;
            ServerPlayer owner = server.getServer().getPlayerList().getPlayer(ownerUuid);
            return owner != null && owner.isAlive() && owner.level() == level()
                    && distanceTo(owner) <= 18.0 && super.canUse();
        }
        @Override public boolean canContinueToUse() {
            if (!independent || following || exploring || guarding || getTarget() != null
                    || !(level() instanceof ServerLevel server)) return false;
            ServerPlayer owner = ownerUuid == null ? null : server.getServer().getPlayerList().getPlayer(ownerUuid);
            // A wander is only allowed while the owner remains nearby; the tick loop
            // guides the companion home if it crosses the personal-space boundary.
            return owner != null && owner.isAlive() && owner.level() == level()
                    && distanceTo(owner) <= 20.0 && super.canContinueToUse();
        }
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
            if (!exploring || following || getTarget() != null || !(level() instanceof ServerLevel server)) return false;
            ServerPlayer owner = ownerUuid == null ? null : server.getServer().getPlayerList().getPlayer(ownerUuid);
            return owner != null && owner.isAlive() && owner.level() == level()
                    && distanceTo(owner) <= 16.0 && super.canContinueToUse();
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