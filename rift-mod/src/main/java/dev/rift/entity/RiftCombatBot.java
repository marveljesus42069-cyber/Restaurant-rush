package dev.rift.entity;

import dev.rift.ai.RiftStrategyLab;

import net.minecraft.core.UUIDUtil;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** Standalone RIFT-inspired combat bot. It deliberately does not inherit companion survival logic. */
public final class RiftCombatBot extends PathfinderMob {
    // Shared for the lifetime of the server process, so RIFT can recognize a
    // returning opponent even after changing targets or being recreated.
    private static final java.util.concurrent.ConcurrentHashMap<UUID, OpponentProfile> OPPONENT_MEMORY =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final class OpponentProfile {
        int leftStrafes;
        int rightStrafes;
        int sprintStarts;
        int sprintStops;
        int weaponSwitches;
        int maceSightings;
        int crystalThreats;
        int totemPops;
        int totemHeldTicks;
        float lastHealth = 20.0F;
        int armorChanges;
        int lastArmor = -1;
        String lastWeapon = "";
        boolean wasSprinting;
        double lastX;
        double lastZ;
        boolean hasPosition;
    }

    private UUID ownerUuid;
    private String style = "auto";
    private RiftStrategyLab.Genome strategyGenome;
    private RiftStrategyLab.Genome activeGenome = RiftStrategyLab.best("auto");
    private UUID strategyTargetUuid;
    private float strategyLastEnemyHealth;
    private float strategyLastOwnHealth = 20.0F;
    private double strategyDamageDealt;
    private double strategyDamageTaken;
    private int strategyTicks;
    private int shieldBlockTicks;
    private int healCooldown;
    private int goldenAppleCharges = 2;
    private boolean healing;
    private ItemStack weaponBeforeHealing = ItemStack.EMPTY;
    private ItemStack chestplateBeforeFlight = ItemStack.EMPTY;
    private int comboCooldown;
    private int comboStage;
    private int jumpResetCooldown;
    private int anchorCooldown;
    private int crystalComboCooldown;
    private int crystalDetonateDelay;
    private UUID activeCrystalUuid;
    private int equipmentRefreshCooldown;
    private boolean helmetRefreshed;
    private boolean chestplateRefreshed;
    private boolean leggingsRefreshed;
    private boolean bootsRefreshed;
    private boolean weaponRefreshed;
    private boolean shieldRefreshed;
    private boolean emergencyTotemPrepared;
    private boolean emergencyTotemSpent;
    private boolean shieldTemporarilyEquipped;
    private int capturedPearlCharges;
    private int pearlCooldown;
    private int pearlComboTicks;
    private float pearlComboDirection = 1.0F;
    private int anchorStage;
    private int anchorDelay;
    private net.minecraft.core.BlockPos firstAnchor = null;
    private net.minecraft.core.BlockPos secondAnchor = null;
    private net.minecraft.core.BlockPos thirdAnchor = null;
    private net.minecraft.core.BlockPos fourthAnchor = null;
    private int crystalSlamTicks;
    private UUID crystalSlamTarget;
    private int spearComboCooldown;
    private int cartCooldown;
    private int cartStage;
    private int cartDelay;
    private UUID cartTargetUuid;
    private net.minecraft.core.BlockPos cartPlacement;
    private net.minecraft.core.BlockPos cartFirePlacement;
    private boolean nextInstaCart = true;
    private int windChargeCooldown;
    private int spearComboTicks;
    private int spearComboStage;
    private UUID spearComboTarget;
    private boolean spearComboHitLanded;
    // The most recently observed opponent profile is mirrored into this bot's
    // entity save data, allowing learning to survive world saves/restarts.
    private UUID rememberedOpponentUuid;
    private OpponentProfile rememberedOpponentProfile;

    public RiftCombatBot(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPathfindingMalus(PathType.LAVA, 24.0F);
        setPersistenceRequired();
        setCustomName(net.minecraft.network.chat.Component.literal("RIFT"));
        setCustomNameVisible(true);
        setItemSlot(EquipmentSlot.MAINHAND, createSharpnessKnockbackSword());
        setItemSlot(EquipmentSlot.HEAD, protectFour(new ItemStack(Items.NETHERITE_HELMET)));
        setItemSlot(EquipmentSlot.CHEST, protectFour(new ItemStack(Items.NETHERITE_CHESTPLATE)));
        setItemSlot(EquipmentSlot.LEGS, protectFour(new ItemStack(Items.NETHERITE_LEGGINGS)));
        setItemSlot(EquipmentSlot.FEET, protectFour(new ItemStack(Items.NETHERITE_BOOTS)));
        setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
    }


    private ItemStack createSharpnessKnockbackSword() {
        ItemStack sword = new ItemStack(Items.NETHERITE_SWORD);
        var enchantments = level().registryAccess().lookupOrThrow(
                net.minecraft.core.registries.Registries.ENCHANTMENT);
        sword.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.SHARPNESS), 5);
        sword.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.KNOCKBACK), 1);
        return sword;
    }

    private boolean isNearlyBroken(ItemStack stack) {
        return stack.isDamageableItem() && stack.getMaxDamage() > 0
                && stack.getMaxDamage() - stack.getDamageValue()
                <= Math.max(8, stack.getMaxDamage() / 10);
    }

    /**
     * Limited durability maintenance: RIFT can replace each core piece once
     * when it is close to breaking. Replacements preserve his intended kit,
     * but the one-time flags prevent endless free equipment regeneration.
     */
    private void maintainEquipment() {
        if (equipmentRefreshCooldown > 0) {
            equipmentRefreshCooldown--;
            return;
        }
        ItemStack head = getItemBySlot(EquipmentSlot.HEAD);
        if (!helmetRefreshed && head.is(Items.NETHERITE_HELMET) && isNearlyBroken(head)) {
            setItemSlot(EquipmentSlot.HEAD, protectFour(new ItemStack(Items.NETHERITE_HELMET)));
            helmetRefreshed = true;
            equipmentRefreshCooldown = 40;
            return;
        }
        ItemStack chest = getItemBySlot(EquipmentSlot.CHEST);
        if (!chestplateRefreshed && chest.is(Items.NETHERITE_CHESTPLATE) && isNearlyBroken(chest)) {
            setItemSlot(EquipmentSlot.CHEST, protectFour(new ItemStack(Items.NETHERITE_CHESTPLATE)));
            chestplateRefreshed = true;
            equipmentRefreshCooldown = 40;
            return;
        }
        ItemStack legs = getItemBySlot(EquipmentSlot.LEGS);
        if (!leggingsRefreshed && legs.is(Items.NETHERITE_LEGGINGS) && isNearlyBroken(legs)) {
            setItemSlot(EquipmentSlot.LEGS, protectFour(new ItemStack(Items.NETHERITE_LEGGINGS)));
            leggingsRefreshed = true;
            equipmentRefreshCooldown = 40;
            return;
        }
        ItemStack feet = getItemBySlot(EquipmentSlot.FEET);
        if (!bootsRefreshed && feet.is(Items.NETHERITE_BOOTS) && isNearlyBroken(feet)) {
            setItemSlot(EquipmentSlot.FEET, protectFour(new ItemStack(Items.NETHERITE_BOOTS)));
            bootsRefreshed = true;
            equipmentRefreshCooldown = 40;
            return;
        }
        ItemStack weapon = getMainHandItem();
        if (!weaponRefreshed && isNearlyBroken(weapon)) {
            ItemStack replacement = weapon.is(Items.NETHERITE_SWORD) ? createSharpnessKnockbackSword()
                    : weapon.is(Items.MACE) ? createBreachMace()
                    : weapon.is(Items.NETHERITE_SPEAR) ? createLungeSpear()
                    : weapon.is(Items.NETHERITE_AXE) ? new ItemStack(Items.NETHERITE_AXE) : ItemStack.EMPTY;
            if (!replacement.isEmpty()) {
                setItemSlot(EquipmentSlot.MAINHAND, replacement);
                weaponRefreshed = true;
                equipmentRefreshCooldown = 40;
                return;
            }
        }
        ItemStack shield = getOffhandItem();
        if (!shieldRefreshed && shield.is(Items.SHIELD) && isNearlyBroken(shield)) {
            setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            shieldRefreshed = true;
            equipmentRefreshCooldown = 40;
        }
    }

    /**
     * RIFT carries a totem by default in survival/adventure-style fights.
     * Creative/spectator owners do not get an artificial totem loadout.
     * A shield is temporarily equipped only for a predicted block window.
     */
    private boolean totemLoadoutEnabled() {
        if (ownerUuid != null && level() instanceof net.minecraft.server.level.ServerLevel server) {
            Player owner = server.getServer().getPlayerList().getPlayer(ownerUuid);
            if (owner != null && (owner.isCreative() || owner.isSpectator())) return false;
        }
        return true;
    }

    private void manageEmergencyTotem() {
        // Keep the shield equipped during ordinary exchanges. Only make one
        // emergency swap to a totem at genuinely critical health, then restore
        // the shield after RIFT has recovered. This avoids wasting attack time
        // cycling the offhand every time a swing is predicted.
        if ("crystal".equals(style)) {
            if (!getOffhandItem().is(Items.TOTEM_OF_UNDYING) && !isUsingItem())
                setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            shieldTemporarilyEquipped = false;
            emergencyTotemPrepared = true;
            return;
        }
        if (!totemLoadoutEnabled()) {
            if (!isUsingItem() && !getOffhandItem().is(Items.SHIELD))
                setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            shieldTemporarilyEquipped = false;
            emergencyTotemPrepared = false;
            return;
        }
        if (getHealth() <= 6.0F && !getOffhandItem().is(Items.TOTEM_OF_UNDYING)
                && !isUsingItem()) {
            setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            emergencyTotemPrepared = true;
        } else if (getHealth() >= 11.0F && getOffhandItem().is(Items.TOTEM_OF_UNDYING)
                && !isUsingItem()) {
            setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            emergencyTotemPrepared = false;
        }
    }

    private boolean hasPlayerItem(net.minecraft.world.entity.LivingEntity entity,
                                  net.minecraft.world.item.Item item) {
        if (!(entity instanceof Player player)) return false;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (inventory.getItem(slot).is(item)) return true;
        }
        return false;
    }

    private boolean hasGroundSupport(Vec3 horizontalDirection) {
        if (horizontalDirection.lengthSqr() < 0.001) return true;
        Vec3 direction = new Vec3(horizontalDirection.x, 0.0, horizontalDirection.z).normalize();
        net.minecraft.core.BlockPos ahead = net.minecraft.core.BlockPos.containing(
                getX() + direction.x * 1.35, getY(), getZ() + direction.z * 1.35);
        return level().getBlockState(ahead.below()).isSolid()
                || level().getBlockState(ahead.below(2)).isSolid();
    }

    private boolean hasNearlyBrokenArmor(net.minecraft.world.entity.LivingEntity entity) {
        for (EquipmentSlot slot : new EquipmentSlot[] {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack armor = entity.getItemBySlot(slot);
            if (armor.isDamageableItem() && armor.getMaxDamage() > 0) {
                int remaining = armor.getMaxDamage() - armor.getDamageValue();
                if (remaining <= Math.max(12, armor.getMaxDamage() / 8)) return true;
            }
        }
        return false;
    }

    private ItemStack createLungeSpear() {
        ItemStack spear = new ItemStack(Items.NETHERITE_SPEAR);
        var enchantments = level().registryAccess().lookupOrThrow(
                net.minecraft.core.registries.Registries.ENCHANTMENT);
        spear.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.LUNGE), 3);
        spear.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.SHARPNESS), 5);
        return spear;
    }

    private ItemStack createBreachMace() {
        ItemStack mace = new ItemStack(Items.MACE);
        var enchantments = level().registryAccess().lookupOrThrow(
                net.minecraft.core.registries.Registries.ENCHANTMENT);
        mace.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.BREACH), 4);
        mace.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.WIND_BURST), 3);
        return mace;
    }

    private ItemStack protectFour(ItemStack armor) {
        var enchantments = level().registryAccess().lookupOrThrow(
                net.minecraft.core.registries.Registries.ENCHANTMENT);
        armor.enchant(enchantments.getOrThrow(
                net.minecraft.world.item.enchantment.Enchantments.PROTECTION), 4);
        return armor;
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.10)
                .add(Attributes.ATTACK_DAMAGE, 1.0)
                .add(Attributes.FOLLOW_RANGE, 96.0);
    }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new AdaptiveFightGoal());
        targetSelector.addGoal(0, new HurtByTargetGoal(this));
        // This is an enemy bot: actively hunt nearby players, including its summoner.
        targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Player.class, true));
        targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, Monster.class, true));
    }

    public void setOwnerUuid(UUID id) { ownerUuid = id; }
    public UUID getOwnerUuid() { return ownerUuid; }

    public void setStyle(String requested) {
        finishStrategyTrial(false);
        style = requested == null ? "auto" : requested.toLowerCase(java.util.Locale.ROOT);
        strategyTargetUuid = null;
        strategyGenome = null;
        activeGenome = RiftStrategyLab.best(style);
        ItemStack weapon = switch (style) {
            case "axe" -> new ItemStack(Items.NETHERITE_AXE);
            case "mace" -> createBreachMace();
            case "spear" -> createLungeSpear();
            case "cart" -> new ItemStack(Items.CROSSBOW);
            default -> createSharpnessKnockbackSword();
        };
        setItemSlot(EquipmentSlot.MAINHAND, weapon);
    }

    public String getStyle() { return style; }

    private void updateStrategyTrial(net.minecraft.world.entity.LivingEntity enemy) {
        if (enemy == null) {
            finishStrategyTrial(false);
            return;
        }
        if (!enemy.isAlive()) {
            finishStrategyTrial(true);
            return;
        }
        if (strategyTargetUuid == null || !strategyTargetUuid.equals(enemy.getUUID())) {
            finishStrategyTrial(false);
            strategyTargetUuid = enemy.getUUID();
            strategyGenome = RiftStrategyLab.beginEncounter(style);
            strategyLastEnemyHealth = enemy.getHealth();
            strategyLastOwnHealth = getHealth();
            strategyDamageDealt = 0.0;
            strategyDamageTaken = 0.0;
            strategyTicks = 0;
        } else {
            strategyDamageDealt += Math.max(0.0F, strategyLastEnemyHealth - enemy.getHealth());
            strategyDamageTaken += Math.max(0.0F, strategyLastOwnHealth - getHealth());
            strategyLastEnemyHealth = enemy.getHealth();
            strategyLastOwnHealth = getHealth();
            strategyTicks++;
        }
        activeGenome = "auto".equals(style)
                ? RiftStrategyLab.fusedFor(enemy, distanceToSqr(enemy), strategyGenome)
                : strategyGenome;
    }

    private void finishStrategyTrial(boolean won) {
        if (strategyTargetUuid == null || strategyGenome == null) return;
        RiftStrategyLab.record(style, strategyGenome.id(), strategyDamageDealt,
                strategyDamageTaken, strategyTicks, won);
        strategyTargetUuid = null;
        strategyGenome = null;
        strategyTicks = 0;
    }

    /**
     * Attribute swap: RIFT switches between a slightly faster pursuit profile
     * and his normal close-combat profile. Base attack damage is always reset
     * to the requested vanilla value of 1.0.
     */
    private void updateCombatAttributes() {
        var movement = getAttribute(Attributes.MOVEMENT_SPEED);
        if (movement == null) return;
        var enemy = getTarget();
        boolean pursuitMode = enemy != null && enemy.isAlive()
                && isSprinting() && !isInWater() && !isInLava()
                && distanceToSqr(enemy) > 25.0 && distanceToSqr(enemy) < 225.0;
        movement.setBaseValue(0.10);
        var attackDamage = getAttribute(Attributes.ATTACK_DAMAGE);
        if (attackDamage != null) attackDamage.setBaseValue(1.0);
    }

    @Override public boolean doHurtTarget(net.minecraft.server.level.ServerLevel serverLevel,
                                         net.minecraft.world.entity.Entity target) {
        boolean fallingMaceHit = getMainHandItem().is(Items.MACE)
                && getDeltaMovement().y < -0.15;
        boolean hit = super.doHurtTarget(serverLevel, target);
        if (hit && fallingMaceHit && target instanceof net.minecraft.world.entity.LivingEntity living) {
            living.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.SLOWNESS, 12, 1), this);
        }
        return hit;
    }

    /** Trigger the visible first-person-style arm swing for scripted combo hits.
     * Vanilla MeleeAttackGoal already swings for ordinary attacks; this helper
     * is used only by the spear-to-mace sequence that calls damage directly.
     */
    private boolean performAnimatedComboHit(net.minecraft.server.level.ServerLevel serverLevel,
                                             net.minecraft.world.entity.Entity target) {
        swing(InteractionHand.MAIN_HAND);
        return doHurtTarget(serverLevel, target);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide()) return;
        if (!isAlive()) { finishStrategyTrial(false); return; }
        updateCombatAttributes();
        if (healCooldown > 0) healCooldown--;
        maintainEquipment();
        manageEmergencyTotem();
        if (tickCount % 2 == 0) dodgeIncomingProjectile();
        manageElytraDive();
        if (comboCooldown > 0) comboCooldown--;
        if (jumpResetCooldown > 0) jumpResetCooldown--;
        if (anchorCooldown > 0) anchorCooldown--;
        if (crystalComboCooldown > 0) crystalComboCooldown--;
        if (pearlCooldown > 0) pearlCooldown--;
        useCapturedPearl();
        tickPearlCombo();
        // A selected mode is exclusive: only auto enables every advanced combat system.
        if ("auto".equals(style) || "crystal".equals(style)) tickDoubleAnchor();
        if ("auto".equals(style) || "cart".equals(style)) tickCartCombo();
        if ("auto".equals(style) || "crystal".equals(style)) {
            tickCrystalCombo();
            tickCrystalStunSlam();
        }
        if ("spear".equals(style) || "auto".equals(style)) {
            if (spearComboCooldown > 0) spearComboCooldown--;
            tickSpearMaceCombo();
        }
        // Break off combat and seek water if environmental damage catches the bot.
        if ((isOnFire() || isInLava()) && tickCount % 10 == 0) {
            setTarget(null);
            setSprinting(true);
            var water = findNearbyWater();
            if (water != null) getNavigation().moveTo(water.getX() + 0.5, water.getY(), water.getZ() + 0.5, 1.0);
        }
        // Finish the golden-apple animation, then restore the weapon that was equipped.
        if (healing && !isUsingItem()) {
            setItemSlot(EquipmentSlot.MAINHAND, weaponBeforeHealing);
            weaponBeforeHealing = ItemStack.EMPTY;
            healing = false;
        }
        // Two emergency golden apples per life: preserve the current weapon and eat
        // only when seriously hurt and actively engaged.
        if (!healing && goldenAppleCharges > 0 && healCooldown == 0
                && getTarget() != null && getHealth() <= getMaxHealth() * 0.45F
                && !isUsingItem()) {
            weaponBeforeHealing = getMainHandItem().copy();
            setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.GOLDEN_APPLE));
            goldenAppleCharges--;
            healCooldown = 600;
            healing = true;
            startUsingItem(InteractionHand.MAIN_HAND);
        }
        // Prioritize threats that are actively attacking the bot's owner.
        if (tickCount % 8 == 0 && ownerUuid != null && level() instanceof net.minecraft.server.level.ServerLevel server) {
            Player owner = server.getServer().getPlayerList().getPlayer(ownerUuid);
            if (owner != null && owner.level() == level()) {
                Monster threat = level().getEntitiesOfClass(Monster.class, getBoundingBox().inflate(24.0),
                        mob -> mob.isAlive() && mob.getTarget() == owner)
                        .stream().min(java.util.Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
                if (threat != null) setTarget(threat);
            }
        }
    }

    /**
     * RIFT uses an Elytra as a real dive tool: it launches from height, glides toward
     * the target, then swaps back to its chestplate after landing.
     */
    private void manageElytraDive() {
        var enemy = getTarget();
        if (enemy != null && enemy.isAlive() && !isInWater() && !isInLava()
                && !onGround() && getY() > enemy.getY() + 2.5
                && distanceToSqr(enemy) > 36.0 && distanceToSqr(enemy) < 900.0) {
            ItemStack chest = getItemBySlot(EquipmentSlot.CHEST);
            if (!chest.is(Items.ELYTRA)) {
                if (chestplateBeforeFlight.isEmpty()) chestplateBeforeFlight = chest.copy();
                setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
            }
            setPose(net.minecraft.world.entity.Pose.FALL_FLYING);
            Vec3 forward = new Vec3(-Math.sin(getYRot() * Math.PI / 180.0), 0.0,
                    Math.cos(getYRot() * Math.PI / 180.0));
            Vec3 velocity = getDeltaMovement();
            setDeltaMovement(velocity.x * 0.94 + forward.x * 0.10,
                    Math.max(-0.55, velocity.y * 0.94 - 0.015),
                    velocity.z * 0.94 + forward.z * 0.10);
            setSprinting(true);
        } else if (onGround() && !chestplateBeforeFlight.isEmpty()) {
            setItemSlot(EquipmentSlot.CHEST, chestplateBeforeFlight);
            chestplateBeforeFlight = ItemStack.EMPTY;
        }
    }

    /**
     * Cart PvP state machine. Alternates the two real cart techniques:
     * Insta Cart fires a burning arrow before placing the rail/cart; Xbow Cart
     * builds fire + rail + TNT minecart first, then shoots through the flame.
     * The minecart is a real TNT minecart entity, so the arrow collision drives
     * the vanilla detonation instead of faking an explosion at the target.
     */
    private void tickCartCombo() {
        if (level().isClientSide()) return;
        if (cartCooldown > 0) cartCooldown--;
        if (cartStage == 1) {
            if (--cartDelay > 0) return;
            net.minecraft.world.entity.Entity found = cartTargetUuid == null
                    ? null : level().getEntity(cartTargetUuid);
            if (!(found instanceof net.minecraft.world.entity.LivingEntity enemy)
                    || !enemy.isAlive() || cartPlacement == null
                    || enemy.distanceToSqr(Vec3.atCenterOf(cartPlacement)) > 30.25
                    || distanceToSqr(Vec3.atCenterOf(cartPlacement)) < 72.25
                    || !level().getBlockState(cartPlacement).isAir()
                    || !level().getBlockState(cartPlacement.below()).isSolid()) {
                resetCartCombo(60);
                return;
            }
            if (placeTntMinecart(cartPlacement)) resetCartCombo(180);
            else resetCartCombo(60);
            return;
        }
        if (cartStage != 0 || cartCooldown > 0 || isInWater() || isInLava()
                || !onGround()) return;
        var enemy = getTarget();
        if (enemy == null || !enemy.isAlive()) return;
        double distance = distanceToSqr(enemy);
        if (distance < 64.0 || distance > 625.0) return;

        // Aim at where the opponent is likely to be when the cart detonates.
        Vec3 predicted = enemy.position().add(enemy.getDeltaMovement().scale(activeGenome.predictionTicks()));
        net.minecraft.core.BlockPos railPos = net.minecraft.core.BlockPos.containing(
                predicted.x, enemy.getY(), predicted.z);
        if (!level().getBlockState(railPos).isAir()
                || !level().getBlockState(railPos.below()).isSolid()
                || distanceToSqr(Vec3.atCenterOf(railPos)) < Math.pow(6.0 + activeGenome.explosiveSafety(), 2.0)
                || enemy.distanceToSqr(Vec3.atCenterOf(railPos)) > 30.25) return;

        Vec3 cartCenter = Vec3.atCenterOf(railPos).add(0.0, 0.05, 0.0);
        Vec3 eye = getEyePosition();
        Vec3 aim = cartCenter.subtract(eye);
        if (aim.lengthSqr() < 1.0) return;
        aim = aim.normalize();

        if (nextInstaCart) {
            // Insta Cart: place a real TNT minecart on a real rail first, then
            // immediately send a flaming arrow into the cart. Firing before
            // the cart existed made the projectile arrive at an empty rail.
            if (!placeTntMinecart(railPos)) return;
            var arrow = net.minecraft.world.entity.EntityTypes.ARROW.create(level(), net.minecraft.world.entity.EntitySpawnReason.TRIGGERED);
            if (arrow == null) {
                level().removeBlock(railPos, false);
                return;
            }
            arrow.setOwner(this);
            arrow.setPos(eye.x, eye.y - 0.12, eye.z);
            arrow.shoot(aim.x, aim.y, aim.z, 3.15F, 0.0F);
            arrow.igniteForSeconds(5.0F);
            if (!level().addFreshEntity(arrow)) {
                level().removeBlock(railPos, false);
                return;
            }
            cartCooldown = 200;
            nextInstaCart = false;
            setSprinting(false);
            getNavigation().stop();
            return;
        }

        // Xbow Cart: prepare a fire block in the projectile lane, place the
        // rail/cart, then send a normal arrow through the flame into the cart.
        Vec3 firePoint = eye.add(cartCenter.subtract(eye).scale(0.72));
        net.minecraft.core.BlockPos firePos = net.minecraft.core.BlockPos.containing(
                firePoint.x, railPos.getY() + 1.0, firePoint.z);
        if (!level().getBlockState(firePos).isAir()
                || !level().getBlockState(firePos.below()).isSolid()) return;
        if (!level().setBlockAndUpdate(firePos,
                net.minecraft.world.level.block.Blocks.FIRE.defaultBlockState())) return;
        if (!placeTntMinecart(railPos)) {
            level().removeBlock(firePos, false);
            return;
        }
        // Xbow Cart: load and fire RIFT's actual crossbow. A manually spawned
        // arrow looked like a bow shot and bypassed crossbow loading, firing,
        // durability and animation mechanics entirely.
        ItemStack crossbow = getMainHandItem();
        if (!crossbow.is(Items.CROSSBOW)) {
            crossbow = new ItemStack(Items.CROSSBOW);
            setItemSlot(EquipmentSlot.MAINHAND, crossbow);
        }
        crossbow.set(net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES,
                net.minecraft.world.item.component.ChargedProjectiles.ofNonEmpty(
                        java.util.List.of(new ItemStack(Items.ARROW))));
        float yaw = (float)(Math.atan2(aim.z, aim.x) * (180.0 / Math.PI)) - 90.0F;
        float pitch = (float)(-Math.atan2(aim.y,
                Math.sqrt(aim.x * aim.x + aim.z * aim.z)) * (180.0 / Math.PI));
        setYRot(yaw);
        setYHeadRot(yaw);
        setXRot(pitch);
        ((net.minecraft.world.item.CrossbowItem)Items.CROSSBOW).performShooting(
                level(), this, InteractionHand.MAIN_HAND, crossbow, 3.15F, 0.0F, null);
        swing(InteractionHand.MAIN_HAND);
        cartCooldown = 220;
        nextInstaCart = true;
        setSprinting(false);
        getNavigation().stop();
    }

    private boolean placeTntMinecart(net.minecraft.core.BlockPos railPos) {
        if (!level().getBlockState(railPos).isAir()
                || !level().getBlockState(railPos.below()).isSolid()) return false;
        if (!level().setBlockAndUpdate(railPos,
                net.minecraft.world.level.block.Blocks.RAIL.defaultBlockState())) return false;
        var cart = net.minecraft.world.entity.EntityTypes.TNT_MINECART.create(level(), net.minecraft.world.entity.EntitySpawnReason.TRIGGERED);
        if (cart == null) {
            level().removeBlock(railPos, false);
            return false;
        }
        cart.setPos(railPos.getX() + 0.5, railPos.getY() + 0.1, railPos.getZ() + 0.5);
        if (!level().addFreshEntity(cart)) {
            level().removeBlock(railPos, false);
            return false;
        }
        return true;
    }

    private void resetCartCombo(int cooldown) {
        cartStage = 0;
        cartDelay = 0;
        cartTargetUuid = null;
        cartPlacement = null;
        cartFirePlacement = null;
        cartCooldown = cooldown;
    }

    /**
     * Four-anchor burst: stage four charged anchors around a grounded target,
     * then detonate them one at a time. Every placement and blast is rechecked
     * against RIFT's safety radius and the target's current position.
     */
    private void tickDoubleAnchor() {
        if (level().isClientSide()) return;
        // Respawn anchors are safe respawn points in the Nether, not explosives.
        // Never start or continue an anchor burst in that dimension.
        if (net.minecraft.world.level.block.RespawnAnchorBlock.isNether(level())) {
            if (anchorStage > 0) {
                removeAnchor(firstAnchor);
                removeAnchor(secondAnchor);
                removeAnchor(thirdAnchor);
                removeAnchor(fourthAnchor);
                firstAnchor = secondAnchor = thirdAnchor = fourthAnchor = null;
                anchorStage = 0;
                anchorDelay = 0;
            }
            return;
        }
        if (anchorStage > 0) {
            if (--anchorDelay > 0) return;
            net.minecraft.core.BlockPos[] anchors = {firstAnchor, secondAnchor, thirdAnchor, fourthAnchor};
            int index = anchorStage - 1;
            var enemy = getTarget();
            net.minecraft.core.BlockPos pos = anchors[index];
            if (enemy != null && enemy.isAlive() && pos != null
                    && enemy.distanceToSqr(Vec3.atCenterOf(pos)) < 100.0
                    && distanceToSqr(Vec3.atCenterOf(pos)) >= 49.0) {
                detonateAnchor(pos);
            } else {
                removeAnchor(pos);
            }
            anchorStage++;
            if (anchorStage <= 4) {
                anchorDelay = 2;
                return;
            }
            firstAnchor = null;
            secondAnchor = null;
            thirdAnchor = null;
            fourthAnchor = null;
            anchorStage = 0;
            anchorCooldown = 220;
            return;
        }

        var enemy = getTarget();
        if (anchorCooldown > 0 || enemy == null || !enemy.isAlive()
                || distanceToSqr(enemy) < 6.25 || distanceToSqr(enemy) > 25.0
                || isInWater() || isInLava() || !onGround()) return;

        net.minecraft.core.BlockPos targetPos = enemy.blockPosition();
        java.util.ArrayList<net.minecraft.core.BlockPos> candidates = new java.util.ArrayList<>();
        int[][] offsets = {{2,0},{-2,0},{0,2},{0,-2},{3,1},{-3,1},{1,3},{1,-3},
                {-1,3},{-1,-3},{3,-1},{-3,-1}};
        for (int[] offset : offsets) {
            net.minecraft.core.BlockPos pos = targetPos.offset(offset[0], 0, offset[1]);
            if (!level().getBlockState(pos).isAir()
                    || !level().getBlockState(pos.below()).isSolid()
                    || distanceToSqr(Vec3.atCenterOf(pos)) < 49.0
                    || enemy.distanceToSqr(Vec3.atCenterOf(pos)) > 36.0) continue;
            candidates.add(pos);
        }
        java.util.ArrayList<net.minecraft.core.BlockPos> chosen = new java.util.ArrayList<>();
        for (net.minecraft.core.BlockPos candidate : candidates) {
            boolean spaced = true;
            for (net.minecraft.core.BlockPos existing : chosen) {
                if (candidate.distSqr(existing) < 4.0) { spaced = false; break; }
            }
            if (spaced) chosen.add(candidate);
            if (chosen.size() == 4) break;
        }
        if (chosen.size() < 4) return;

        // Place genuine, initially uncharged Respawn Anchor blocks, then charge
        // each one through four real block-state charge steps (the same state
        // transitions produced by feeding Glowstone to an anchor).
        firstAnchor = chosen.get(0);
        secondAnchor = chosen.get(1);
        thirdAnchor = chosen.get(2);
        fourthAnchor = chosen.get(3);
        java.util.ArrayList<net.minecraft.core.BlockPos> placed = new java.util.ArrayList<>();
        for (net.minecraft.core.BlockPos pos : chosen) {
            net.minecraft.world.level.block.state.BlockState anchor =
                    net.minecraft.world.level.block.Blocks.RESPAWN_ANCHOR.defaultBlockState();
            if (!level().setBlockAndUpdate(pos, anchor)) {
                for (net.minecraft.core.BlockPos previous : placed) removeAnchor(previous);
                firstAnchor = null;
                secondAnchor = null;
                thirdAnchor = null;
                fourthAnchor = null;
                return;
            }
            placed.add(pos);
            for (int charge = 1; charge <= 4; charge++) {
                anchor = level().getBlockState(pos).setValue(
                        net.minecraft.world.level.block.RespawnAnchorBlock.CHARGE, charge);
                if (!level().setBlockAndUpdate(pos, anchor)) {
                    for (net.minecraft.core.BlockPos previous : placed) removeAnchor(previous);
                    firstAnchor = null;
                    secondAnchor = null;
                    thirdAnchor = null;
                    fourthAnchor = null;
                    return;
                }
            }
        }
        anchorStage = 1;
        anchorDelay = 2;
        setSprinting(false);
        getNavigation().stop();
    }

    /**
     * Crystal PvP: use an existing obsidian/bedrock crystal base near the target,
     * but only when RIFT has enough separation to avoid trading his own blast.
     * The short fuse is cancelled if the target leaves the blast area or RIFT
     * moves into the danger zone.
     */
    private void tickCrystalCombo() {
        if (level().isClientSide()) return;
        var enemy = getTarget();
        if (activeCrystalUuid != null) {
            if (crystalDetonateDelay > 0) crystalDetonateDelay--;
            if (crystalDetonateDelay > 0) return;
            net.minecraft.world.entity.Entity active = level().getEntity(activeCrystalUuid);
            if (active instanceof EndCrystal crystal) {
                boolean targetInRange = enemy != null && enemy.isAlive()
                        && enemy.distanceToSqr(crystal.position()) <= 49.0;
                boolean selfSafe = distanceToSqr(crystal) >= 64.0;
                if (targetInRange && selfSafe
                        && level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                    // Damage the actual End Crystal entity. Vanilla handles its
                    // native crystal explosion, block damage and entity damage.
                    crystal.hurtServer(serverLevel,
                            level().damageSources().mobAttack(RiftCombatBot.this), 1.0F);
                    if (enemy instanceof net.minecraft.world.entity.LivingEntity) {
                        crystalSlamTarget = enemy.getUUID();
                        crystalSlamTicks = 32;
                    }
                } else {
                    // Do not leave an armed crystal behind when the target moved
                    // out of range or RIFT entered its own blast radius.
                    crystal.discard();
                }
            }
            activeCrystalUuid = null;
            crystalComboCooldown = 120;
            return;
        }
        if (crystalComboCooldown > 0 || anchorStage > 0 || enemy == null || !enemy.isAlive()
                || distanceToSqr(enemy) < 6.25 || distanceToSqr(enemy) > 64.0
                || !onGround() || isInWater() || isInLava()) return;

        net.minecraft.core.BlockPos center = enemy.blockPosition();
        net.minecraft.core.BlockPos best = null;
        boolean needsObsidian = false;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) {
            net.minecraft.core.BlockPos base = center.offset(dx, 0, dz);
            var state = level().getBlockState(base);
            boolean existingCrystalBase = state.is(net.minecraft.world.level.block.Blocks.OBSIDIAN)
                    || state.is(net.minecraft.world.level.block.Blocks.BEDROCK);
            boolean canPlaceObsidian = state.isAir()
                    && level().getBlockState(base.below()).isSolid();
            if (!existingCrystalBase && !canPlaceObsidian) continue;
            net.minecraft.core.BlockPos spawn = base.above();
            if (!level().getBlockState(spawn).isAir()
                    || !level().getBlockState(spawn.above()).isAir()
                    || !level().getFluidState(spawn).isEmpty()
                    || !level().getFluidState(spawn.above()).isEmpty()) continue;
            Vec3 crystalPosition = Vec3.atBottomCenterOf(spawn);
            if (enemy.distanceToSqr(crystalPosition) > 36.0
                    || distanceToSqr(crystalPosition) < 72.25) continue;
            double candidateDistance = enemy.distanceToSqr(crystalPosition);
            if (candidateDistance < bestDistance) {
                best = base;
                needsObsidian = canPlaceObsidian;
                bestDistance = candidateDistance;
            }
        }
        if (best == null) return;

        // If the arena has no ready-made base, place a real obsidian block on
        // solid ground first. EndCrystal is the genuine vanilla entity; its
        // hurtServer call below invokes the native power-6 crystal explosion.
        if (needsObsidian && !level().setBlockAndUpdate(best,
                net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState())) return;
        EndCrystal crystal = new EndCrystal(level(), best.getX() + 0.5,
                best.getY() + 1.0, best.getZ() + 0.5);
        crystal.setPos(best.getX() + 0.5, best.getY() + 1.0, best.getZ() + 0.5);
        crystal.setShowBottom(true);
        if (!level().addFreshEntity(crystal)) {
            if (needsObsidian) level().setBlockAndUpdate(best,
                    net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            return;
        }
        activeCrystalUuid = crystal.getUUID();
        crystalDetonateDelay = 2;
        setSprinting(true);
        getNavigation().stop();
    }

    /**
     * Crystal-to-mace stun slam follow-up. After a successful crystal burst,
     * RIFT closes on the same opponent, equips the Breach/Wind Burst mace and
     * attempts a real falling hit. The existing hit hook applies Slowness.
     */
    private void tickCrystalStunSlam() {
        if (crystalSlamTicks <= 0) return;
        crystalSlamTicks--;
        net.minecraft.world.entity.Entity found = crystalSlamTarget == null
                ? null : level().getEntity(crystalSlamTarget);
        if (!(found instanceof net.minecraft.world.entity.LivingEntity enemy)
                || !enemy.isAlive() || distanceToSqr(enemy) > 196.0 || isInWater() || isInLava()) {
            crystalSlamTicks = 0;
            crystalSlamTarget = null;
            return;
        }
        if (!getMainHandItem().is(Items.MACE)) setItemSlot(EquipmentSlot.MAINHAND, createBreachMace());
        lookControl.setLookAt(enemy, 45.0F, 45.0F);
        Vec3 toward = enemy.position().subtract(position());
        Vec3 horizontal = new Vec3(toward.x, 0.0, toward.z);
        if (onGround() && horizontal.lengthSqr() > 0.01 && horizontal.lengthSqr() < 144.0
                && level().getBlockState(blockPosition().above(2)).isAir()) {
            Vec3 direction = horizontal.normalize();
            Vec3 velocity = getDeltaMovement();
            setDeltaMovement(velocity.x * 0.25 + direction.x * 0.30,
                    0.78, velocity.z * 0.25 + direction.z * 0.30);
            setSprinting(true);
        } else if (getDeltaMovement().y < -0.12 && distanceToSqr(enemy) < 20.25) {
            setSprinting(true);
        }
        if (crystalSlamTicks == 0) crystalSlamTarget = null;
    }

    /**
     * Spear-lunge to mace stun-slam. RIFT commits to a short horizontal burst
     * with a Lunge III Netherite Spear, lands one spear jab, then swaps to the
     * Breach/Wind Burst mace and converts the remaining momentum into a falling
     * hit. The existing falling-mace hit hook applies the brief Slowness stun.
     */
    private void tickSpearMaceCombo() {
        if (level().isClientSide() || isInWater() || isInLava()) return;
        if (spearComboStage == 0) {
            var enemy = getTarget();
            if (!(enemy instanceof net.minecraft.world.entity.LivingEntity living)
                    || !living.isAlive() || !onGround() || spearComboCooldown > 0
                    || distanceToSqr(living) < 25.0 || distanceToSqr(living) > 144.0
                    || living.isBlocking() || getRandom().nextInt(5) != 0
                    || !level().getBlockState(blockPosition().above(2)).isAir()) return;
            spearComboTarget = living.getUUID();
            spearComboStage = 1;
            spearComboTicks = 22;
            spearComboHitLanded = false;
            setItemSlot(EquipmentSlot.MAINHAND, createLungeSpear());
            lookControl.setLookAt(living, 45.0F, 35.0F);
            Vec3 delta = living.position().subtract(position());
            Vec3 direction = new Vec3(delta.x, 0.0, delta.z);
            if (direction.lengthSqr() < 0.01) {
                spearComboStage = 0;
                spearComboTarget = null;
                return;
            }
            direction = direction.normalize();
            Vec3 current = getDeltaMovement();
            // Simulate a controlled Lunge burst instead of a huge one-tick
            // velocity spike. Navigation carries the approach so the spear can
            // actually connect instead of overshooting the target.
            setDeltaMovement(current.x * 0.35 + direction.x * 0.42,
                    Math.max(0.0, current.y), current.z * 0.35 + direction.z * 0.42);
            setSprinting(true);
            getNavigation().moveTo(living, 1.45);
            return;
        }

        spearComboTicks--;
        net.minecraft.world.entity.Entity found = spearComboTarget == null
                ? null : level().getEntity(spearComboTarget);
        if (!(found instanceof net.minecraft.world.entity.LivingEntity enemy)
                || !enemy.isAlive() || distanceToSqr(enemy) > 225.0 || spearComboTicks <= 0) {
            spearComboStage = 0;
            spearComboTarget = null;
            spearComboCooldown = 75;
            return;
        }
        lookControl.setLookAt(enemy, 50.0F, 40.0F);
        if (spearComboStage == 1) {
            Vec3 toEnemy = enemy.position().subtract(position());
            Vec3 horizontal = new Vec3(toEnemy.x, 0.0, toEnemy.z);
            if (horizontal.lengthSqr() > 0.01 && distanceToSqr(enemy) > 6.25) {
                Vec3 dir = horizontal.normalize();
                Vec3 motion = getDeltaMovement();
                setDeltaMovement(motion.x * 0.78 + dir.x * 0.16,
                        motion.y, motion.z * 0.78 + dir.z * 0.16);
                getNavigation().moveTo(enemy, 1.5);
            } else {
                getNavigation().stop();
            }
            if (!spearComboHitLanded && distanceToSqr(enemy) <= 6.25
                    && level() instanceof net.minecraft.server.level.ServerLevel server) {
                spearComboHitLanded = performAnimatedComboHit(server, enemy);
                if (spearComboHitLanded) {
                    spearComboStage = 2;
                    spearComboTicks = 24;
                    setItemSlot(EquipmentSlot.MAINHAND, createBreachMace());
                    Vec3 toward = enemy.position().subtract(position());
                    Vec3 dir = new Vec3(toward.x, 0.0, toward.z);
                    if (dir.lengthSqr() > 0.01) dir = dir.normalize();
                    Vec3 motion = getDeltaMovement();
                    setDeltaMovement(motion.x * 0.35 + dir.x * 0.14,
                            0.48, motion.z * 0.35 + dir.z * 0.14);
                    setSprinting(true);
                }
            }
        } else if (spearComboStage == 2) {
            if (getDeltaMovement().y < -0.12 && distanceToSqr(enemy) <= 20.25
                    && level() instanceof net.minecraft.server.level.ServerLevel server) {
                performAnimatedComboHit(server, enemy);
                spearComboStage = 0;
                spearComboTarget = null;
                spearComboCooldown = 85;
            }
        }
        if (spearComboStage != 0 && spearComboTicks <= 0) {
            spearComboStage = 0;
            spearComboTarget = null;
            spearComboCooldown = 85;
        }
    }

    private void detonateAnchor(net.minecraft.core.BlockPos pos) {
        if (pos == null || net.minecraft.world.level.block.RespawnAnchorBlock.isNether(level())) return;
        net.minecraft.world.level.block.state.BlockState state = level().getBlockState(pos);
        if (!state.is(net.minecraft.world.level.block.Blocks.RESPAWN_ANCHOR)
                || state.getValue(net.minecraft.world.level.block.RespawnAnchorBlock.CHARGE) <= 0) return;

        // A wrong-dimension Respawn Anchor uses Minecraft's native bad-respawn-
        // point explosion damage type, full block interaction, and vanilla blast
        // damage/knockback. ExplosionInteraction.NONE was the reason the old
        // "detonation" only removed the block and dealt no damage or terrain damage.
        Vec3 center = Vec3.atCenterOf(pos);
        level().setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        level().explode(this, level().damageSources().badRespawnPointExplosion(center),
                null, center, 5.0F, true, Level.ExplosionInteraction.BLOCK);
    }

    private void removeAnchor(net.minecraft.core.BlockPos pos) {
        if (pos != null && level().getBlockState(pos).is(
                net.minecraft.world.level.block.Blocks.RESPAWN_ANCHOR)) {
            level().setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        }
    }

    /** Evade projectiles whose predicted path passes close to the bot. */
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
            // A pearl that is about to hit RIFT is intercepted before it can teleport
            // its thrower behind the bot. Other projectiles are dodged normally.
            if (projectile.getType().toString().toLowerCase(java.util.Locale.ROOT).contains("ender_pearl")
                    && relative.lengthSqr() < 3.0 && closest.lengthSqr() < 1.0) {
                projectile.discard();
                capturedPearlCharges = Math.min(2, capturedPearlCharges + 1);
                continue;
            }
            if (relative.lengthSqr() < 64.0 && closest.lengthSqr() < 2.25) {
                double cross = relative.x * velocity.z - relative.z * velocity.x;
                float side = cross >= 0.0 ? -1.0F : 1.0F;
                getMoveControl().strafe(-0.2F, side * 1.15F);
                if (onGround()) jumpControl.jump();
                setSprinting(true);
                return;
            }
        }
    }


    /**
     * Spend a caught pearl charge to reposition behind a distant target.
     * randomTeleport checks for a safe landing spot, so RIFT does not blindly
     * teleport into walls, lava, or an occupied block.
     */
    private void useCapturedPearl() {
        if (capturedPearlCharges <= 0 || pearlCooldown > 0 || getTarget() == null
                || !getTarget().isAlive() || isPassenger() || isVehicle()) return;
        var enemy = getTarget();
        double distance = distanceToSqr(enemy);
        if (distance < 144.0 || distance > 784.0 || isInWater() || isInLava()) return;
        Vec3 facing = new Vec3(-Math.sin(enemy.getYRot() * Math.PI / 180.0), 0.0,
                Math.cos(enemy.getYRot() * Math.PI / 180.0));
        Vec3 behind = enemy.position().subtract(facing.scale(1.8));
        if (randomTeleport(behind.x, enemy.getY(), behind.z, true)) {
            capturedPearlCharges--;
            pearlCooldown = 100;
            pearlComboTicks = 10;
            pearlComboDirection = getRandom().nextBoolean() ? 1.0F : -1.0F;
            playSound(SoundEvents.ENDERMAN_TELEPORT, 1.0F, 1.0F);
            setSprinting(true);
        }
    }

    /**
     * Follow a successful pearl reposition with a short, adaptive re-entry:
     * close distance while alternating the approach angle so the first sword
     * exchange is not a predictable straight-line rush. Normal attack timing
     * and damage remain controlled by Minecraft's combat system.
     */
    private void tickPearlCombo() {
        var enemy = getTarget();
        if (pearlComboTicks <= 0 || enemy == null || !enemy.isAlive()) return;
        pearlComboTicks--;
        Vec3 toEnemy = enemy.position().subtract(position());
        Vec3 horizontal = new Vec3(toEnemy.x, 0.0, toEnemy.z);
        if (horizontal.lengthSqr() < 0.01) return;
        Vec3 forward = horizontal.normalize();
        Vec3 lateral = new Vec3(-forward.z, 0.0, forward.x).scale(pearlComboDirection);
        double speed = pearlComboTicks > 5 ? 0.30 : 0.18;
        Vec3 current = getDeltaMovement();
        setDeltaMovement(current.x * 0.35 + forward.x * speed + lateral.x * 0.10,
                current.y, current.z * 0.35 + forward.z * speed + lateral.z * 0.10);
        setSprinting(true);
        lookControl.setLookAt(enemy, 40.0F, 30.0F);
        if (pearlComboTicks == 5) pearlComboDirection = -pearlComboDirection;
    }

    /** Find a nearby water block to extinguish fire damage. */
    private net.minecraft.core.BlockPos findNearbyWater() {
        net.minecraft.core.BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        net.minecraft.core.BlockPos origin = blockPosition();
        for (int dx = -8; dx <= 8; dx++) for (int dy = -4; dy <= 4; dy++) for (int dz = -8; dz <= 8; dz++) {
            net.minecraft.core.BlockPos pos = origin.offset(dx, dy, dz);
            if (level().getBlockState(pos).getFluidState().is(net.minecraft.tags.FluidTags.WATER)
                    && level().getBlockState(pos.above()).isAir()) {
                double distance = pos.distToCenterSqr(position());
                if (distance < bestDistance) { best = pos; bestDistance = distance; }
            }
        }
        return best;
    }

    private final class AdaptiveFightGoal extends MeleeAttackGoal {
        private int decisionTicks;
        // Short-lived opponent model: remember repeated shield and jump habits
        // for the current target, then let the weapon selector counter those habits.
        private UUID observedTarget;
        private OpponentProfile opponentProfile;
        private int shieldMemoryTicks;
        private int aerialMemoryTicks;
        private int targetJumpCount;
        private boolean previousTargetAirborne;
        // Short-term W/S-tap recognition from the opponent's radial movement.
        private int forwardBursts;
        private int backwardBursts;
        private int lastRadialDirection;
        // Learn the opponent's swing rhythm and pre-raise the shield against
        // repeated, timed attacks instead of reacting only after the swing begins.
        private boolean previousEnemySwing;
        private int lastEnemySwingTick = -100;
        private int enemySwingInterval = 10;
        private int enemySwingSamples;
        // Recognize repeated close-range attack strings and their approach style.
        private int enemyComboAttacks;
        private int enemyComboPressureTicks;
        private int enemyComboSprintAttacks;
        private int enemyComboAerialAttacks;
        private int maceSlamCooldown;
        private int crystalEvadeTicks;
        private UUID lastCountedCrystal;
        private int phase;
        private int phaseTicks;
        private int sprintReset;
        private float strafe = 1.0F;
        // Measure close-range exchange progress over short windows. This is
        // deliberately conservative: health loss is observable, but a blocked
        // or out-of-range swing is not directly exposed as a reliable hit event.
        private int exchangeTicks;
        private int noProgressWindows;
        private float exchangeHealthSnapshot = 20.0F;

        AdaptiveFightGoal() { super(RiftCombatBot.this, 1.0, true); }

        @Override public void tick() {
            super.tick();
            var enemy = getTarget();
            updateStrategyTrial(enemy);
            if (enemy == null || !enemy.isAlive()) { setSprinting(false); return; }
            double distance = distanceToSqr(enemy);
            if (maceSlamCooldown > 0) maceSlamCooldown--;
            lookControl.setLookAt(enemy, 35.0F, 35.0F);

            boolean enemySwinging = enemy.getAttackAnim(0.0F) > 0.55F;
            if (enemyComboPressureTicks > 0) enemyComboPressureTicks--;
            if (enemySwinging && !previousEnemySwing) {
                int interval = tickCount - lastEnemySwingTick;
                if (lastEnemySwingTick >= 0 && interval >= 5 && interval <= 40) {
                    enemySwingInterval = enemySwingSamples == 0 ? interval
                            : (enemySwingInterval * 2 + interval) / 3;
                    enemySwingSamples = Math.min(5, enemySwingSamples + 1);
                }
                // A close attack string is a sequence of real observed swing
                // animations, not guessed damage events. Track whether it relies
                // on sprint entries or aerial hits so RIFT can vary its counter.
                if (distance < 25.0 && hasLineOfSight(enemy)) {
                    if (interval >= 5 && interval <= 18)
                        enemyComboAttacks = Math.min(6, enemyComboAttacks + 1);
                    else enemyComboAttacks = 1;
                    if (enemy.isSprinting())
                        enemyComboSprintAttacks = Math.min(6, enemyComboSprintAttacks + 1);
                    if (!enemy.onGround())
                        enemyComboAerialAttacks = Math.min(6, enemyComboAerialAttacks + 1);
                    if (enemyComboAttacks >= 3) enemyComboPressureTicks = 12;
                } else {
                    enemyComboAttacks = 0;
                    enemyComboSprintAttacks = Math.max(0, enemyComboSprintAttacks - 1);
                    enemyComboAerialAttacks = Math.max(0, enemyComboAerialAttacks - 1);
                }
                lastEnemySwingTick = tickCount;
            }
            previousEnemySwing = enemySwinging;
            int ticksSinceEnemySwing = tickCount - lastEnemySwingTick;
            boolean predictedEnemySwing = enemySwingSamples >= 2
                    && ticksSinceEnemySwing >= enemySwingInterval - 2
                    && ticksSinceEnemySwing <= enemySwingInterval + 1;

            // Learn from actual exchange outcomes. If RIFT stays close and has
            // line of sight but the opponent's health does not fall across two
            // 20-tick windows, abandon the current angle and try a different
            // lateral/approach phase. A health decrease clears the failure count.
            if (distance < 25.0 && hasLineOfSight(enemy)) {
                if (++exchangeTicks >= 20) {
                    if (enemy.getHealth() < exchangeHealthSnapshot - 0.25F) {
                        noProgressWindows = 0;
                    } else {
                        noProgressWindows = Math.min(4, noProgressWindows + 1);
                    }
                    exchangeHealthSnapshot = enemy.getHealth();
                    exchangeTicks = 0;
                }
            } else {
                exchangeTicks = 0;
                exchangeHealthSnapshot = enemy.getHealth();
                if (distance >= 36.0) noProgressWindows = Math.max(0, noProgressWindows - 1);
            }

            // Learn the current opponent's repeated habits instead of reacting only
            // to a single frame. The model resets when RIFT changes targets.
            UUID targetId = enemy.getUUID();
            if (!targetId.equals(observedTarget)) {
                observedTarget = targetId;
                opponentProfile = OPPONENT_MEMORY.computeIfAbsent(targetId, ignored -> new OpponentProfile());
                if (targetId.equals(rememberedOpponentUuid) && rememberedOpponentProfile != null) {
                    copyOpponentProfile(rememberedOpponentProfile, opponentProfile);
                }
                rememberedOpponentUuid = targetId;
                rememberedOpponentProfile = opponentProfile;
                shieldMemoryTicks = 0;
                aerialMemoryTicks = 0;
                targetJumpCount = 0;
                previousTargetAirborne = false;
                previousEnemySwing = false;
                lastEnemySwingTick = -100;
                enemySwingInterval = 10;
                enemySwingSamples = 0;
                enemyComboAttacks = 0;
                enemyComboPressureTicks = 0;
                enemyComboSprintAttacks = 0;
                enemyComboAerialAttacks = 0;
                exchangeTicks = 0;
                noProgressWindows = 0;
                exchangeHealthSnapshot = enemy.getHealth();
            }
            // Read equipment changes and survival resources as part of the opponent model.
            if (opponentProfile != null) {
                rememberedOpponentProfile = opponentProfile;
                int armor = enemy.getArmorValue();
                if (opponentProfile.lastArmor >= 0 && armor != opponentProfile.lastArmor)
                    opponentProfile.armorChanges = Math.min(100, opponentProfile.armorChanges + 1);
                opponentProfile.lastArmor = armor;
                boolean hasTotem = enemy.getMainHandItem().is(Items.TOTEM_OF_UNDYING)
                        || enemy.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
                if (hasTotem) opponentProfile.totemHeldTicks = Math.min(200, opponentProfile.totemHeldTicks + 1);
                else opponentProfile.totemHeldTicks = Math.max(0, opponentProfile.totemHeldTicks - 1);
                // A totem restores the victim from its lethal-health state.
                // Detect the recovery edge rather than counting the approach to 1 HP.
                float observedHealth = enemy.getHealth();
                if (enemy.isAlive() && opponentProfile.lastHealth <= 1.0F
                        && observedHealth > 1.0F && opponentProfile.totemHeldTicks > 0) {
                    opponentProfile.totemPops = Math.min(20, opponentProfile.totemPops + 1);
                    // A popped totem is a strong signal to avoid wasting a
                    // committed burst; force a brief spacing/reset decision.
                    noProgressWindows = Math.max(noProgressWindows, 1);
                    phaseTicks = Math.max(phaseTicks, 8);
                }
                opponentProfile.lastHealth = observedHealth;
            }
            // Recognize repeated forward/backward pressure changes (W/S taps).
            Vec3 enemyToBot = position().subtract(enemy.position());
            Vec3 horizontalEnemyToBot = new Vec3(enemyToBot.x, 0.0, enemyToBot.z);
            int radialDirection = 0;
            if (horizontalEnemyToBot.lengthSqr() > 0.01) {
                double radialVelocity = enemy.getDeltaMovement().dot(horizontalEnemyToBot.normalize());
                if (radialVelocity > 0.065) radialDirection = 1;
                else if (radialVelocity < -0.065) radialDirection = -1;
            }
            if (radialDirection != 0 && lastRadialDirection != 0
                    && radialDirection != lastRadialDirection) {
                if (radialDirection > 0) forwardBursts = Math.min(12, forwardBursts + 1);
                else backwardBursts = Math.min(12, backwardBursts + 1);
            }
            if (radialDirection != 0) lastRadialDirection = radialDirection;
            if (tickCount % 30 == 0) {
                forwardBursts = Math.max(0, forwardBursts - 1);
                backwardBursts = Math.max(0, backwardBursts - 1);
            }

            // Learn lateral movement and sprint-reset habits from actual movement.
            if (opponentProfile != null) {
                double dx = enemy.getX() - opponentProfile.lastX;
                double dz = enemy.getZ() - opponentProfile.lastZ;
                if (opponentProfile.hasPosition && dx * dx + dz * dz > 0.0004) {
                    Vec3 towardBot = position().subtract(enemy.position());
                    double cross = towardBot.x * dz - towardBot.z * dx;
                    if (cross > 0.0) opponentProfile.leftStrafes = Math.min(100, opponentProfile.leftStrafes + 1);
                    else if (cross < 0.0) opponentProfile.rightStrafes = Math.min(100, opponentProfile.rightStrafes + 1);
                }
                opponentProfile.lastX = enemy.getX();
                opponentProfile.lastZ = enemy.getZ();
                opponentProfile.hasPosition = true;
                if (enemy.isSprinting() && !opponentProfile.wasSprinting)
                    opponentProfile.sprintStarts = Math.min(100, opponentProfile.sprintStarts + 1);
                if (!enemy.isSprinting() && opponentProfile.wasSprinting)
                    opponentProfile.sprintStops = Math.min(100, opponentProfile.sprintStops + 1);
                opponentProfile.wasSprinting = enemy.isSprinting();

                String weapon = enemy.getMainHandItem().getItem().toString();
                if (!weapon.equals(opponentProfile.lastWeapon)) {
                    if (!opponentProfile.lastWeapon.isEmpty())
                        opponentProfile.weaponSwitches = Math.min(100, opponentProfile.weaponSwitches + 1);
                    // Count a mace being equipped, not every tick it remains held.
                    if (enemy.getMainHandItem().is(Items.MACE))
                        opponentProfile.maceSightings = Math.min(100, opponentProfile.maceSightings + 1);
                    opponentProfile.lastWeapon = weapon;
                }
            }
            if (enemy.isBlocking()) shieldMemoryTicks = Math.min(60, shieldMemoryTicks + 3);
            else shieldMemoryTicks = Math.max(0, shieldMemoryTicks - 1);
            boolean targetAirborne = !enemy.onGround();
            if (targetAirborne && !previousTargetAirborne) {
                targetJumpCount = Math.min(12, targetJumpCount + 1);
                aerialMemoryTicks = Math.min(50, aerialMemoryTicks + 8);
            }
            previousTargetAirborne = targetAirborne;
            if (aerialMemoryTicks > 0) aerialMemoryTicks--;

            // Crystal and charged-anchor awareness: leave the blast zone instead of
            // trying to trade hits while an explosive is armed nearby.
            boolean explosiveDanger = evadeExplosiveThreats();
            if (explosiveDanger) {
                setSprinting(true);
                getNavigation().stop();
                return;
            }

            // Do not cancel a golden-apple use to attack.
            if (healing) { setSprinting(false); getNavigation().stop(); return; }

            // Low-health survival decision: if no apple is currently available,
            // create space instead of repeatedly trading while one hit from death.
            // Re-enter once health recovers or the opponent is no longer close.
            if (getHealth() <= getMaxHealth() * 0.15F && goldenAppleCharges <= 0
                    && healCooldown > 0 && distance < 36.0 && enemy.isAlive()) {
                Vec3 away = position().subtract(enemy.position());
                away = new Vec3(away.x, 0.0, away.z);
                if (away.lengthSqr() < 0.01) away = new Vec3(1.0, 0.0, 0.0);
                away = away.normalize();
                Vec3 escape = position().add(away.scale(7.0));
                setSprinting(true);
                getNavigation().moveTo(escape.x, escape.y, escape.z, 1.0);
                getMoveControl().strafe(-0.55F, strafe * 0.8F);
                return;
            }

            // Raise the offhand shield briefly when a nearby opponent begins a swing.
            if (isUsingItem() && getUsedItemHand() == InteractionHand.OFF_HAND) {
                if (--shieldBlockTicks <= 0) {
                    stopUsingItem();
                    if (shieldTemporarilyEquipped && totemLoadoutEnabled()) {
                        setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                        shieldTemporarilyEquipped = false;
                    }
                } else { setSprinting(false); return; }
            }
            boolean shouldBlock = distance < 16.0
                    && (enemySwinging || (predictedEnemySwing
                    && !enemy.getMainHandItem().is(Items.MACE))
                    || (enemyComboPressureTicks > 0 && !enemy.getMainHandItem().is(Items.MACE)
                    && ticksSinceEnemySwing >= enemySwingInterval - 1));
            if (!isUsingItem() && shouldBlock
                    && (getOffhandItem().is(Items.SHIELD)
                    || (totemLoadoutEnabled() && getOffhandItem().is(Items.TOTEM_OF_UNDYING)))) {
                if (getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                    setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                    shieldTemporarilyEquipped = true;
                }
                shieldBlockTicks = predictedEnemySwing ? 4 : 5 + getRandom().nextInt(4);
                startUsingItem(InteractionHand.OFF_HAND);
                setSprinting(false);
                return;
            }

            boolean shield = enemy.isBlocking();
            // Break a learned combo's line: sprint-heavy strings get a sharper
            // lateral angle; aerial strings get a grounded sidestep rather than
            // jumping into the opponent's next hit.
            if (enemyComboPressureTicks > 0 && distance < 25.0) {
                Vec3 enemyMotion = enemy.getDeltaMovement();
                double cross = enemyMotion.x * (getZ() - enemy.getZ())
                        - enemyMotion.z * (getX() - enemy.getX());
                if (Math.abs(cross) > 0.015) strafe = cross > 0.0 ? -1.0F : 1.0F;
                if (enemyComboSprintAttacks >= 2) {
                    sprintReset = Math.max(sprintReset, 2);
                    phase = 1;
                    phaseTicks = Math.max(phaseTicks, 5);
                }
                if (enemyComboAerialAttacks >= 2) {
                    jumpResetCooldown = Math.max(jumpResetCooldown, 3);
                    phase = 2;
                    phaseTicks = Math.max(phaseTicks, 4);
                }
            }
            // Mirror a predictable strafe rather than following directly behind it.
            if (opponentProfile != null) {
                int left = opponentProfile.leftStrafes;
                int right = opponentProfile.rightStrafes;
                if (left > right + 4) strafe = -1.0F;
                else if (right > left + 4) strafe = 1.0F;
                // Frequent sprint resets call for shorter, less telegraphed sprint bursts.
                if (opponentProfile.sprintStops > 5 && opponentProfile.sprintStops > opponentProfile.sprintStarts)
                    sprintReset = Math.max(sprintReset, 1 + getRandom().nextInt(3));
            }
            if ("auto".equals(style)) {
                // If the opponent repeatedly taps backward to escape, cut off the
                // retreat line rather than chasing their current position.
                if (backwardBursts >= 3 && distance > 9.0 && distance < 144.0) {
                    Vec3 retreatMotion = enemy.getDeltaMovement();
                    double intercept = Math.min(5.0, Math.sqrt(distance) * 0.45);
                    getNavigation().moveTo(
                            enemy.getX() + Math.max(-1.8, Math.min(1.8, retreatMotion.x * intercept)),
                            enemy.getY(),
                            enemy.getZ() + Math.max(-1.8, Math.min(1.8, retreatMotion.z * intercept)),
                            1.65);
                    setSprinting(true);
                }
                // Combine live reads with remembered habits: a target that repeatedly
                // raises a shield can still draw the axe just after lowering it, while
                // frequent jumpers get anticipated with the mace.
                boolean shieldHabit = shield || shieldMemoryTicks >= 12;
                boolean aerialOpening = distance < 64.0
                        && (enemy.getDeltaMovement().y < -0.15 || enemy.getY() > getY() + 1.25);
                boolean jumpHabit = aerialMemoryTicks >= 8 || (targetJumpCount >= 3 && targetAirborne);
                boolean armorNearBreak = hasNearlyBrokenArmor(enemy);
                boolean armoredTarget = enemy.getArmorValue() >= 15 && !armorNearBreak;
                boolean finishingWindow = enemy.getHealth() <= enemy.getMaxHealth() * 0.35F;
                boolean maceThreat = opponentProfile != null && opponentProfile.maceSightings >= 3;
                boolean opponentHasTotem = opponentProfile != null
                        && (opponentProfile.totemHeldTicks > 0 || opponentProfile.totemPops > 0);
                boolean enemyHasPearl = hasPlayerItem(enemy, Items.ENDER_PEARL);
                boolean enemyHasGapple = hasPlayerItem(enemy, Items.GOLDEN_APPLE);
                boolean enemyHasCrystals = hasPlayerItem(enemy, Items.END_CRYSTAL);
                boolean enemyHasAnchorKit = hasPlayerItem(enemy, Items.RESPAWN_ANCHOR)
                        && hasPlayerItem(enemy, Items.GLOWSTONE);
                if (enemyHasPearl && distance > 36.0 && distance < 225.0) {
                    // A player with pearls can escape or flank; keep moving off-axis
                    // instead of offering a stationary, predictable chase line.
                    strafe = getRandom().nextBoolean() ? 1.0F : -1.0F;
                }
                if ((enemyHasCrystals || enemyHasAnchorKit) && distance < 64.0) {
                    // Explosive kits demand constant lateral movement while RIFT
                    // watches for an actual placed crystal or charged anchor.
                    strafe = getRandom().nextBoolean() ? 1.0F : -1.0F;
                }
                boolean enemyEatingGoldenApple = enemy.isUsingItem()
                        && enemy.getUseItem().is(Items.GOLDEN_APPLE);
                if ((enemyEatingGoldenApple || (enemyHasGapple
                        && enemy.getHealth() < enemy.getMaxHealth() * 0.70F))
                        && distance < 64.0) {
                    // Punish the healing window: close the gap and vary the entry
                    // angle instead of allowing a free golden-apple reset.
                    setSprinting(true);
                    strafe = getRandom().nextBoolean() ? 1.0F : -1.0F;
                    phaseTicks = Math.max(phaseTicks, 5);
                }
                // Opponents repeatedly swapping armor are likely changing combat sets;
                // keep the weapon choice responsive instead of locking into a long phase.
                if (opponentProfile != null && opponentProfile.armorChanges > 3)
                    decisionTicks = Math.min(decisionTicks, 1);
                if (opponentHasTotem && distance < 36.0) {
                    // A totem user is harder to finish in one burst: keep moving and
                    // avoid predictable stationary swings while maintaining pressure.
                    strafe = getRandom().nextBoolean() ? 1.0F : -1.0F;
                }
                ItemStack counterWeapon = shieldHabit ? new ItemStack(Items.NETHERITE_AXE)
                        : (aerialOpening || jumpHabit || armoredTarget) && !finishingWindow
                        ? createBreachMace() : new ItemStack(Items.NETHERITE_SWORD);
                // Against a repeatedly observed mace user, favor lateral movement and
                // avoid jumping into their falling-attack window.
                if (maceThreat && distance < 25.0 && enemy.getDeltaMovement().y < -0.05) {
                    // A known mace user is descending inside close range: break
                    // the vertical trade with a fast lateral escape, not a jump.
                    Vec3 away = position().subtract(enemy.position());
                    away = new Vec3(away.x, 0.0, away.z);
                    if (away.lengthSqr() < 0.001) away = new Vec3(1.0, 0.0, 0.0);
                    away = away.normalize();
                    double sideSign = getRandom().nextBoolean() ? 1.0 : -1.0;
                    Vec3 side = new Vec3(-away.z * sideSign, 0.0, away.x * sideSign);
                    Vec3 current = getDeltaMovement();
                    setDeltaMovement(current.x * 0.25 + away.x * 0.12 + side.x * 0.48,
                            current.y, current.z * 0.25 + away.z * 0.12 + side.z * 0.48);
                    setSprinting(false);
                    getNavigation().stop();
                    return;
                }
                if (!ItemStack.isSameItem(getMainHandItem(), counterWeapon))
                    setItemSlot(EquipmentSlot.MAINHAND, counterWeapon.is(Items.NETHERITE_SWORD)
                            ? createSharpnessKnockbackSword() : counterWeapon);
            }
            boolean axe = getMainHandItem().is(Items.NETHERITE_AXE);
            boolean mace = getMainHandItem().is(Items.MACE);
            boolean hurt = getHealth() < getMaxHealth() * Math.min(0.65F, 0.4F * activeGenome.defenseBias());
            // Keep the base attack attribute at the normal vanilla value.
            // Weapon damage and enchantments come from the equipped item instead.

            if (--decisionTicks <= 0) {
                // Hold each movement choice long enough to look intentional.
                // Rapid phase flips were making RIFT jitter and run side-to-side.
                decisionTicks = 8 + getRandom().nextInt(7);
                phaseTicks = 8 + getRandom().nextInt(8);
                if (getRandom().nextInt(5) == 0) strafe = -strafe;
                // RIFT does not panic-disengage when hurt: he keeps pressure on
                // the opponent and changes angles instead of backing away.
                if (axe && shield) phase = getRandom().nextInt(3) == 0 ? 2 : 0;
                else if (mace) phase = getRandom().nextInt(4) == 0 ? 3 : getRandom().nextInt(3);
                else phase = getRandom().nextInt(4);
                // Repeated no-progress exchanges trigger a deliberate tactical
                // switch: change the strafe side and use a wider/angled entry.
                if (noProgressWindows >= 2) {
                    strafe = -strafe;
                    phase = getRandom().nextBoolean() ? 1 : 2;
                    phaseTicks = 10 + getRandom().nextInt(6);
                    noProgressWindows = 0;
                }
                if (distance > 4.0 && distance < 225.0
                        && getRandom().nextFloat() < Math.min(0.9F, 0.25F * activeGenome.aggression())) {
                    setSprinting(true);
                    sprintReset = 0;
                } else if (getRandom().nextBoolean()) {
                    sprintReset = 2 + getRandom().nextInt(4);
                }
            }

            if (sprintReset > 0) { sprintReset--; setSprinting(false); }
            else if (distance > 4.0 && distance < 225.0) setSprinting(true);

            if (phaseTicks > 0 && distance > 2.0 && distance < 100.0) {
                phaseTicks--;
                float forward = switch (phase) {
                    case 0 -> 1.0F;
                    case 1 -> 0.45F;
                    case 2 -> 0.15F;
                    case 3 -> 0.75F;
                    default -> 0.7F;
                };
                float side = switch (phase) {
                    case 0 -> strafe * activeGenome.strafeScale() * (axe && shield ? 0.08F : 0.22F);
                    case 1, 3 -> strafe * activeGenome.strafeScale() * (mace ? 0.32F : 0.42F);
                    case 2 -> -strafe * activeGenome.strafeScale() * 0.48F;
                    default -> strafe * activeGenome.strafeScale() * 0.5F;
                };
                if (hurt) side *= activeGenome.defenseBias();
                float safeForward = forward;
                float safeSide = side;
                double yaw = getYRot() * Math.PI / 180.0;
                Vec3 forwardVector = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw)).scale(forward);
                Vec3 sideVector = new Vec3(-Math.sin(yaw + Math.PI / 2.0), 0.0,
                        Math.cos(yaw + Math.PI / 2.0)).scale(side);
                if (forward > 0.1F && !hasGroundSupport(forwardVector)) safeForward = 0.0F;
                if (Math.abs(side) > 0.1F && !hasGroundSupport(sideVector)) safeSide = 0.0F;
                // Let path navigation handle the approach. Repeated STRAFE
                // commands at medium range fought the path controller and made
                // RIFT wobble/side-step instead of walking naturally.
                // Only use a small, deliberate orbit once inside melee range.
                if (distance <= 9.0) {
                    getNavigation().stop();
                    getMoveControl().strafe(Math.min(0.35F, safeForward),
                            Math.max(-0.30F, Math.min(0.30F, safeSide)));
                }
            }

            // Jump-reset timing: hop as a combo is about to reconnect, then sprint
            // back in. This varies the reset timing so it is not a fixed macro.
            boolean enemyMaceDropThreat = opponentProfile != null
                    && opponentProfile.maceSightings >= 3
                    && enemy.getMainHandItem().is(Items.MACE)
                    && enemy.getDeltaMovement().y < -0.05;
            // Set up a real falling mace hit against grounded, armored targets.
            // The lead vector accounts for their current movement so the jump is
            // aimed at where they are going, not where they were.
            if (mace && maceSlamCooldown == 0 && onGround() && enemy.onGround()
                    && enemy.getArmorValue() >= 12 && !enemy.isBlocking()
                    && !enemyMaceDropThreat && !enemy.getMainHandItem().is(Items.MACE)
                    && distance > 9.0 && distance < 36.0
                    && level().getBlockState(blockPosition().above(2)).isAir()
                    && getRandom().nextFloat() < activeGenome.jumpChance()) {
                Vec3 predictedTarget = enemy.position().add(enemy.getDeltaMovement().scale(3.0));
                Vec3 toward = predictedTarget.subtract(position());
                toward = new Vec3(toward.x, 0.0, toward.z);
                if (toward.lengthSqr() > 0.01) {
                    toward = toward.normalize();
                    Vec3 current = getDeltaMovement();
                    setDeltaMovement(current.x * 0.35 + toward.x * 0.28,
                            0.42, current.z * 0.35 + toward.z * 0.28);
                    setSprinting(true);
                    maceSlamCooldown = 50;
                    jumpResetCooldown = Math.max(jumpResetCooldown, 8);
                }
            }
            boolean usefulJumpWindow = !enemy.onGround()
                    || enemy.getY() > getY() + 0.65
                    || (enemyComboPressureTicks > 0 && distance > 9.0 && distance < 30.0)
                    || (distance > 16.0 && distance < 30.0
                    && getRandom().nextFloat() < activeGenome.jumpChance());
            if (jumpResetCooldown == 0 && onGround() && !enemyMaceDropThreat
                    && distance < 49.0 && usefulJumpWindow) {
                jumpControl.jump();
                // Longer recovery prevents repeated bunny-hops and two-block
                // vertical spikes while retaining occasional real jump resets.
                jumpResetCooldown = 14 + getRandom().nextInt(9);
            }
            // Short randomized hit strings: sprint-in, lateral hit angle, then a
            // quick re-engage. Vanilla attack cooldown still governs actual hit rate.
            if (comboCooldown == 0 && distance < 16.0 && phaseTicks > 0) {
                comboStage = (comboStage + 1) % 3;
                comboCooldown = Math.max(2, Math.round((3 + getRandom().nextInt(3)) / activeGenome.comboTempo()));
                if (comboStage == 0) setSprinting(true);
                else if (comboStage == 1) getMoveControl().strafe(0.35F, strafe);
                else getMoveControl().strafe(1.0F, -strafe * 0.55F);
            }
            if (distance > 12.0 && getRandom().nextInt(7) == 0) {
                // Lead a moving target slightly so pursuit cuts off its path
                // instead of repeatedly aiming at the position it just left.
                Vec3 targetMotion = enemy.getDeltaMovement();
                double leadTicks = Math.min(activeGenome.predictionTicks(), Math.sqrt(distance) * 0.35);
                double leadX = Math.max(-1.5, Math.min(1.5, targetMotion.x * leadTicks));
                double leadZ = Math.max(-1.5, Math.min(1.5, targetMotion.z * leadTicks));
                getNavigation().moveTo(enemy.getX() + leadX, enemy.getY(),
                        enemy.getZ() + leadZ, 1.15 + activeGenome.aggression() * 0.2 + getRandom().nextDouble() * 0.25);
            }
        }

        private boolean evadeExplosiveThreats() {
            EndCrystal crystal = level().getEntitiesOfClass(EndCrystal.class,
                    getBoundingBox().inflate(10.0), e -> e.isAlive()
                            && (activeCrystalUuid == null || !e.getUUID().equals(activeCrystalUuid)))
                    .stream().min(java.util.Comparator.comparingDouble(RiftCombatBot.this::distanceToSqr))
                    .orElse(null);
            net.minecraft.core.BlockPos chargedAnchor = null;
            if (anchorStage == 0) {
                net.minecraft.core.BlockPos origin = blockPosition();
                for (int dx = -4; dx <= 4 && chargedAnchor == null; dx++)
                    for (int dy = -2; dy <= 2 && chargedAnchor == null; dy++)
                        for (int dz = -4; dz <= 4; dz++) {
                            net.minecraft.core.BlockPos pos = origin.offset(dx, dy, dz);
                            var state = level().getBlockState(pos);
                            if (state.is(net.minecraft.world.level.block.Blocks.RESPAWN_ANCHOR)
                                    && state.getValue(net.minecraft.world.level.block.RespawnAnchorBlock.CHARGE) > 0
                                    && pos.distToCenterSqr(position()) < 56.25) {
                                chargedAnchor = pos;
                                break;
                            }
                        }
            }
            Vec3 threat = crystal != null ? crystal.position()
                    : chargedAnchor != null ? Vec3.atCenterOf(chargedAnchor) : null;
            if (crystal != null && getTarget() != null && getTarget().isAlive()
                    && distanceToSqr(crystal) >= 64.0
                    && getTarget().distanceToSqr(crystal.position()) <= 49.0
                    && level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                // Detonate an enemy crystal when the target is in range and RIFT
                // has a conservative eight-block safety margin.
                crystal.hurtServer(serverLevel, level().damageSources().mobAttack(RiftCombatBot.this), 1.0F);
                return true;
            }
            if (threat == null) return false;
            Vec3 away = position().subtract(threat);
            away = new Vec3(away.x, 0.0, away.z);
            if (away.lengthSqr() < 0.001) away = new Vec3(1.0, 0.0, 0.0);
            away = away.normalize();
            Vec3 side = new Vec3(-away.z, 0.0, away.x).scale(strafe);
            Vec3 velocity = getDeltaMovement();
            setDeltaMovement(velocity.x * 0.35 + away.x * 0.38 + side.x * 0.16,
                    velocity.y, velocity.z * 0.35 + away.z * 0.38 + side.z * 0.16);
            // Count each crystal once, not once per AI tick while it remains nearby.
            if (opponentProfile != null && crystal != null
                    && !crystal.getUUID().equals(lastCountedCrystal)) {
                opponentProfile.crystalThreats = Math.min(100, opponentProfile.crystalThreats + 1);
                lastCountedCrystal = crystal.getUUID();
            }
            crystalEvadeTicks = 6;
            return true;
        }

        @Override public void stop() { super.stop(); setSprinting(false); }
    }

    private static void copyOpponentProfile(OpponentProfile from, OpponentProfile to) {
        to.leftStrafes = from.leftStrafes;
        to.rightStrafes = from.rightStrafes;
        to.sprintStarts = from.sprintStarts;
        to.sprintStops = from.sprintStops;
        to.weaponSwitches = from.weaponSwitches;
        to.maceSightings = from.maceSightings;
        to.crystalThreats = from.crystalThreats;
        to.totemPops = from.totemPops;
        to.totemHeldTicks = from.totemHeldTicks;
        to.lastHealth = from.lastHealth;
        to.armorChanges = from.armorChanges;
        to.lastArmor = from.lastArmor;
        to.lastWeapon = from.lastWeapon;
        to.wasSprinting = from.wasSprinting;
        to.lastX = from.lastX;
        to.lastZ = from.lastZ;
        to.hasPosition = from.hasPosition;
    }

    @Override protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
        super.addAdditionalSaveData(output);
        if (ownerUuid != null) output.store("RiftOwner", UUIDUtil.CODEC, ownerUuid);
        output.putString("RiftStyle", style);
        output.putInt("RiftGoldenAppleCharges", goldenAppleCharges);
        output.putBoolean("RiftHelmetRefreshed", helmetRefreshed);
        output.putBoolean("RiftChestplateRefreshed", chestplateRefreshed);
        output.putBoolean("RiftLeggingsRefreshed", leggingsRefreshed);
        output.putBoolean("RiftBootsRefreshed", bootsRefreshed);
        output.putBoolean("RiftWeaponRefreshed", weaponRefreshed);
        output.putBoolean("RiftShieldRefreshed", shieldRefreshed);
        output.putBoolean("RiftEmergencyTotemPrepared", emergencyTotemPrepared);
        output.putBoolean("RiftEmergencyTotemSpent", emergencyTotemSpent);
        if (rememberedOpponentUuid != null && rememberedOpponentProfile != null) {
            OpponentProfile p = rememberedOpponentProfile;
            output.store("RiftRememberedOpponent", UUIDUtil.CODEC, rememberedOpponentUuid);
            output.putInt("RiftOppLeft", p.leftStrafes);
            output.putInt("RiftOppRight", p.rightStrafes);
            output.putInt("RiftOppSprintStarts", p.sprintStarts);
            output.putInt("RiftOppSprintStops", p.sprintStops);
            output.putInt("RiftOppWeaponSwitches", p.weaponSwitches);
            output.putInt("RiftOppMaceSightings", p.maceSightings);
            output.putInt("RiftOppCrystalThreats", p.crystalThreats);
            output.putInt("RiftOppTotemPops", p.totemPops);
            output.putInt("RiftOppTotemTicks", p.totemHeldTicks);
            output.putInt("RiftOppArmorChanges", p.armorChanges);
            output.putInt("RiftOppLastArmor", p.lastArmor);
            output.putFloat("RiftOppLastHealth", p.lastHealth);
            output.putString("RiftOppLastWeapon", p.lastWeapon);
            output.putBoolean("RiftOppWasSprinting", p.wasSprinting);
            output.putDouble("RiftOppLastX", p.lastX);
            output.putDouble("RiftOppLastZ", p.lastZ);
            output.putBoolean("RiftOppHasPosition", p.hasPosition);
        }
        // Keep a bounded roster so RIFT can recognize several returning opponents
        // after a world restart, not only the most recently targeted player.
        java.util.LinkedHashMap<UUID, OpponentProfile> savedProfiles = new java.util.LinkedHashMap<>();
        if (rememberedOpponentUuid != null && rememberedOpponentProfile != null)
            savedProfiles.put(rememberedOpponentUuid, rememberedOpponentProfile);
        OPPONENT_MEMORY.forEach((id, profile) -> {
            if (savedProfiles.size() < 12) savedProfiles.putIfAbsent(id, profile);
        });
        StringBuilder memory = new StringBuilder();
        savedProfiles.forEach((id, profile) -> {
            if (memory.length() > 0) memory.append(';');
            memory.append(id).append(',')
                    .append(profile.leftStrafes).append(',')
                    .append(profile.rightStrafes).append(',')
                    .append(profile.sprintStarts).append(',')
                    .append(profile.sprintStops).append(',')
                    .append(profile.weaponSwitches).append(',')
                    .append(profile.maceSightings).append(',')
                    .append(profile.crystalThreats).append(',')
                    .append(profile.totemPops).append(',')
                    .append(profile.totemHeldTicks).append(',')
                    .append(profile.lastHealth).append(',')
                    .append(profile.armorChanges).append(',')
                    .append(profile.lastArmor).append(',')
                    .append(profile.lastWeapon).append(',')
                    .append(profile.wasSprinting).append(',')
                    .append(profile.lastX).append(',')
                    .append(profile.lastZ).append(',')
                    .append(profile.hasPosition);
        });
        output.putString("RiftOpponentMemory", memory.toString());
    }

    @Override protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        ownerUuid = input.read("RiftOwner", UUIDUtil.CODEC).orElse(null);
        goldenAppleCharges = input.getIntOr("RiftGoldenAppleCharges", 2);
        helmetRefreshed = input.getBooleanOr("RiftHelmetRefreshed", false);
        chestplateRefreshed = input.getBooleanOr("RiftChestplateRefreshed", false);
        leggingsRefreshed = input.getBooleanOr("RiftLeggingsRefreshed", false);
        bootsRefreshed = input.getBooleanOr("RiftBootsRefreshed", false);
        weaponRefreshed = input.getBooleanOr("RiftWeaponRefreshed", false);
        shieldRefreshed = input.getBooleanOr("RiftShieldRefreshed", false);
        emergencyTotemPrepared = input.getBooleanOr("RiftEmergencyTotemPrepared", false);
        emergencyTotemSpent = input.getBooleanOr("RiftEmergencyTotemSpent", false);
        rememberedOpponentUuid = input.read("RiftRememberedOpponent", UUIDUtil.CODEC).orElse(null);
        if (rememberedOpponentUuid != null) {
            OpponentProfile p = new OpponentProfile();
            p.leftStrafes = input.getIntOr("RiftOppLeft", 0);
            p.rightStrafes = input.getIntOr("RiftOppRight", 0);
            p.sprintStarts = input.getIntOr("RiftOppSprintStarts", 0);
            p.sprintStops = input.getIntOr("RiftOppSprintStops", 0);
            p.weaponSwitches = input.getIntOr("RiftOppWeaponSwitches", 0);
            p.maceSightings = input.getIntOr("RiftOppMaceSightings", 0);
            p.crystalThreats = input.getIntOr("RiftOppCrystalThreats", 0);
            p.totemPops = input.getIntOr("RiftOppTotemPops", 0);
            p.totemHeldTicks = input.getIntOr("RiftOppTotemTicks", 0);
            p.armorChanges = input.getIntOr("RiftOppArmorChanges", 0);
            p.lastArmor = input.getIntOr("RiftOppLastArmor", -1);
            p.lastHealth = input.getFloatOr("RiftOppLastHealth", 20.0F);
            p.lastWeapon = input.getStringOr("RiftOppLastWeapon", "");
            p.wasSprinting = input.getBooleanOr("RiftOppWasSprinting", false);
            p.lastX = input.getDoubleOr("RiftOppLastX", 0.0);
            p.lastZ = input.getDoubleOr("RiftOppLastZ", 0.0);
            p.hasPosition = input.getBooleanOr("RiftOppHasPosition", false);
            rememberedOpponentProfile = p;
            OPPONENT_MEMORY.put(rememberedOpponentUuid, p);
        }
        // Load the bounded opponent roster. Older saves without this field still
        // retain compatibility through the single-opponent fields above.
        String encodedMemory = input.getStringOr("RiftOpponentMemory", "");
        if (!encodedMemory.isEmpty()) {
            for (String record : encodedMemory.split(";")) {
                String[] fields = record.split(",", -1);
                if (fields.length != 18) continue;
                try {
                    UUID id = UUID.fromString(fields[0]);
                    OpponentProfile p = new OpponentProfile();
                    p.leftStrafes = Integer.parseInt(fields[1]);
                    p.rightStrafes = Integer.parseInt(fields[2]);
                    p.sprintStarts = Integer.parseInt(fields[3]);
                    p.sprintStops = Integer.parseInt(fields[4]);
                    p.weaponSwitches = Integer.parseInt(fields[5]);
                    p.maceSightings = Integer.parseInt(fields[6]);
                    p.crystalThreats = Integer.parseInt(fields[7]);
                    p.totemPops = Integer.parseInt(fields[8]);
                    p.totemHeldTicks = Integer.parseInt(fields[9]);
                    p.lastHealth = Float.parseFloat(fields[10]);
                    p.armorChanges = Integer.parseInt(fields[11]);
                    p.lastArmor = Integer.parseInt(fields[12]);
                    p.lastWeapon = fields[13];
                    p.wasSprinting = Boolean.parseBoolean(fields[14]);
                    p.lastX = Double.parseDouble(fields[15]);
                    p.lastZ = Double.parseDouble(fields[16]);
                    p.hasPosition = Boolean.parseBoolean(fields[17]);
                    OPPONENT_MEMORY.put(id, p);
                } catch (IllegalArgumentException ignored) {
                    // Ignore a malformed profile without preventing the bot loading.
                }
            }
        }
        setStyle(input.getStringOr("RiftStyle", "auto"));
    }
}
