package dev.mythlings.entity;

import dev.mythlings.companion.CompanionMod;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/** Delayed survival respawns; companions are mortal but return to their owner. */
public final class CompanionRespawns {
    private static final List<Pending> PENDING = new ArrayList<>();
    private CompanionRespawns() {}

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(CompanionRespawns::tick);
    }

    public static void queue(UUID owner, ResourceKey<Level> dimension, net.minecraft.world.phys.Vec3 deathPos) {
        PENDING.removeIf(p -> p.owner.equals(owner));
        PENDING.add(new Pending(owner, dimension, deathPos.x, deathPos.y, deathPos.z, 100));
    }

    private static void tick(MinecraftServer server) {
        Iterator<Pending> it = PENDING.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            ServerPlayer owner = server.getPlayerList().getPlayer(p.owner);
            if (owner == null) { p.ticks--; if (p.ticks <= 0) it.remove(); continue; }
            if (--p.ticks > 0) continue;
            ServerLevel level = (ServerLevel) owner.level();
            var type = CompanionMod.CHATGPT_COMPANION;
            if (type != null) {
                var companion = type.create(level, EntitySpawnReason.COMMAND);
                if (companion != null) {
                    BlockPos base = owner.blockPosition().relative(owner.getDirection().getOpposite(), 2);
                    BlockPos safe = level.getBlockState(base).isAir() && level.getBlockState(base.above()).isAir()
                            && level.getBlockState(base.below()).isSolid() ? base : owner.blockPosition().above();
                    companion.snapTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5, owner.getYRot(), 0);
                    companion.setOwnerUuid(owner.getUUID());
                    level.addFreshEntity(companion);
                    owner.sendSystemMessage(net.minecraft.network.chat.Component.literal("ChatGPT has respawned and is back with you."));
                }
            }
            it.remove();
        }
    }

    private static final class Pending {
        final UUID owner; final ResourceKey<Level> dimension;
        final double x, y, z; int ticks;
        Pending(UUID owner, ResourceKey<Level> dimension, double x, double y, double z, int ticks) {
            this.owner = owner; this.dimension = dimension; this.x = x; this.y = y; this.z = z; this.ticks = ticks;
        }
    }
}