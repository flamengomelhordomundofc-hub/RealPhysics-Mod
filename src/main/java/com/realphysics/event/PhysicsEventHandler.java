package com.realphysics.event;

import com.realphysics.config.PhysicsConfig;
import com.realphysics.network.PhysicsNetwork;
import com.realphysics.physics.MaterialPhysics;
import com.realphysics.physics.PhysicsWorld;
import com.realphysics.physics.StructuralIntegrity;
import com.realphysics.wind.WindManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class PhysicsEventHandler {

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !PhysicsConfig.physicsEnabled) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }

        BlockPos pos = event.getPos().immutable();
        BlockState state = event.getState();
        Player player = event.getPlayer();

        if (state.isAir()) {
            return;
        }

        boolean eligibleSolid = MaterialPhysics.isSolidPhysicsEligible(serverLevel, pos, state);
        MaterialPhysics.Properties props = MaterialPhysics.getProperties(state);

        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 0.5;
        double cz = pos.getZ() + 0.5;

        // Direcao do golpe do jogador para dar impulso natural aos pedacos soltos
        Vec3 pushDir = Vec3.ZERO;
        if (player != null) {
            Vec3 delta = new Vec3(cx - player.getX(), cy - player.getEyeY(), cz - player.getZ());
            if (delta.lengthSqr() > 1e-4) {
                pushDir = delta.normalize();
            }
        }
        final Vec3 finalPush = pushDir;

        // Executa logo apos o Minecraft remover o bloco do mundo (evita nascer preso no proprio voxel)
        serverLevel.getServer().execute(() -> {
            if (!serverLevel.isLoaded(pos)) {
                return;
            }
            BlockState nowState = serverLevel.getBlockState(pos);
            if (!nowState.isAir() && nowState.blocksMotion()) {
                return; // Bloco foi restaurado/impedido por outro mod
            }

            PhysicsWorld world = PhysicsWorld.get(serverLevel);
            world.wakeBodiesNear(pos, 3.0);

            // Efeito de estilhacos, fragmentos 3D e nuvem de poeira sincronizados
            PhysicsNetwork.sendBlockImpact(serverLevel, state, cx, cy, cz, 5.8, props.shatters);

            // Solta blocos fisicos rigidos reais que caem, quicam, rolam e interagem com o cenario
            if (eligibleSolid && !props.shatters) {
                int pieceCount = switch (PhysicsConfig.physicsQuality) {
                    case LOW -> 1;
                    case MEDIUM -> 2;
                    case HIGH -> 2;
                    case ULTRA -> 3;
                };

                for (int i = 0; i < pieceCount; i++) {
                    double ox = (serverLevel.random.nextDouble() - 0.5) * 0.42;
                    double oy = (serverLevel.random.nextDouble() - 0.5) * 0.42;
                    double oz = (serverLevel.random.nextDouble() - 0.5) * 0.42;
                    Vector3d spawnPos = new Vector3d(cx + ox, cy + oy, cz + oz);

                    double scale = (pieceCount == 1)
                            ? (0.68 + serverLevel.random.nextDouble() * 0.14)
                            : (0.44 + serverLevel.random.nextDouble() * 0.14);

                    Vector3d vel = new Vector3d(
                            finalPush.x * 1.4 + ox * 4.5 + (serverLevel.random.nextDouble() - 0.5) * 1.6,
                            1.1 + serverLevel.random.nextDouble() * 1.5,
                            finalPush.z * 1.4 + oz * 4.5 + (serverLevel.random.nextDouble() - 0.5) * 1.6
                    );
                    Vector3d spin = new Vector3d(
                            (serverLevel.random.nextDouble() - 0.5) * 9.0,
                            (serverLevel.random.nextDouble() - 0.5) * 9.0,
                            (serverLevel.random.nextDouble() - 0.5) * 9.0
                    );

                    world.spawnBlockBody(serverLevel, state, spawnPos, scale, vel, spin);
                }
            }

            // Verifica estabilidade estrutural e possiveis desmoronamentos nos vizinhos
            StructuralIntegrity.onBlockRemoved(serverLevel, pos);
        });
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.isCanceled() || !PhysicsConfig.physicsEnabled) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }

        BlockPos pos = event.getPos().immutable();
        BlockState placed = event.getPlacedBlock();
        if (placed.isAir()) {
            return;
        }

        PhysicsWorld.get(serverLevel).wakeBodiesNear(pos, 2.5);

        if (PhysicsConfig.placementAnimation) {
            int faceOrdinal = Direction.UP.ordinal();
            Entity entity = event.getEntity();
            if (entity != null) {
                double dx = entity.getX() - (pos.getX() + 0.5);
                double dy = entity.getEyeY() - (pos.getY() + 0.5);
                double dz = entity.getZ() - (pos.getZ() + 0.5);
                Direction approxDir = Direction.getNearest(dx, dy, dz);
                faceOrdinal = approxDir.ordinal();
            }
            PhysicsNetwork.sendPlacementAnim(serverLevel, pos, placed, faceOrdinal);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (!PhysicsConfig.physicsEnabled) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }

        Explosion explosion = event.getExplosion();
        Vec3 expPos = explosion.getPosition();
        List<BlockPos> affected = event.getAffectedBlocks();

        float estimatedRadius = (float) Math.max(2.5, Math.min(10.0, Math.cbrt(Math.max(1, affected.size())) * 1.15));

        // Captura amostra de blocos atingidos antes de virarem ar para arremessa-los fisicamente
        List<BlockPos> shuffled = new ArrayList<>(affected);
        Collections.shuffle(shuffled);

        int maxFlyingBlocks = switch (PhysicsConfig.physicsQuality) {
            case LOW -> 6;
            case MEDIUM -> 12;
            case HIGH -> 18;
            case ULTRA -> 26;
        };

        List<BlockPos> launchPositions = new ArrayList<>(maxFlyingBlocks);
        List<BlockState> launchStates = new ArrayList<>(maxFlyingBlocks);
        List<BlockPos> rimChecks = new ArrayList<>(12);

        for (int i = 0; i < shuffled.size(); i++) {
            BlockPos bp = shuffled.get(i).immutable();
            BlockState bs = serverLevel.getBlockState(bp);
            if (launchPositions.size() < maxFlyingBlocks && MaterialPhysics.isSolidPhysicsEligible(serverLevel, bp, bs)) {
                launchPositions.add(bp);
                launchStates.add(bs);
            }
            if (rimChecks.size() < 10) {
                rimChecks.add(bp);
            }
        }

        serverLevel.getServer().execute(() -> {
            PhysicsWorld world = PhysicsWorld.get(serverLevel);

            // Arremessa corpos rigidos ja existentes na area
            world.applyExplosion(serverLevel, expPos.x, expPos.y, expPos.z, estimatedRadius);

            // Lanca blocos inteiros/medios arrancados pela explosao girando pelo ceu
            for (int i = 0; i < launchPositions.size(); i++) {
                BlockPos bp = launchPositions.get(i);
                BlockState bs = launchStates.get(i);

                double bx = bp.getX() + 0.5;
                double by = bp.getY() + 0.5;
                double bz = bp.getZ() + 0.5;

                double dx = bx - expPos.x;
                double dy = (by - expPos.y) + 0.65;
                double dz = bz - expPos.z;
                double len = Math.max(0.25, Math.sqrt(dx * dx + dy * dy + dz * dz));

                double speed = (5.5 + serverLevel.random.nextDouble() * 8.5) * Math.min(1.6, estimatedRadius / 3.2);
                Vector3d vel = new Vector3d((dx / len) * speed, (dy / len) * speed + 2.8, (dz / len) * speed);
                Vector3d spin = new Vector3d(
                        (serverLevel.random.nextDouble() - 0.5) * 14.0,
                        (serverLevel.random.nextDouble() - 0.5) * 14.0,
                        (serverLevel.random.nextDouble() - 0.5) * 14.0
                );

                double scale = 0.72 + serverLevel.random.nextDouble() * 0.26;
                world.spawnBlockBody(serverLevel, bs, new Vector3d(bx, by, bz), scale, vel, spin);

                if (i < 4) {
                    PhysicsNetwork.sendBlockImpact(serverLevel, bs, bx, by, bz, 9.0, MaterialPhysics.getProperties(bs).shatters);
                }
            }

            // Desmorona estruturas danificadas nas bordas da cratera
            for (int i = 0; i < rimChecks.size(); i++) {
                StructuralIntegrity.onBlockRemoved(serverLevel, rimChecks.get(i));
            }
        });
    }

    @SubscribeEvent
    public void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (event.level.isClientSide || !(event.level instanceof ServerLevel serverLevel)) {
            return;
        }

        WindManager.tickServer(serverLevel);
        StructuralIntegrity.tick(serverLevel);
        PhysicsWorld.get(serverLevel).tick(serverLevel);
    }

    @SubscribeEvent
    public void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            PhysicsNetwork.sendSyncBodySnapshotToPlayer(player, PhysicsWorld.get(level).getBodies());
        }
    }

    @SubscribeEvent
    public void onPlayerChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            PhysicsNetwork.sendSyncBodySnapshotToPlayer(player, PhysicsWorld.get(level).getBodies());
        }
    }

    @SubscribeEvent
    public void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            PhysicsWorld.unload(serverLevel);
            StructuralIntegrity.unload(serverLevel);
            WindManager.unload(serverLevel);
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        PhysicsWorld.clearAllWorlds();
        StructuralIntegrity.clearAll();
        WindManager.clearAll();
    }
          }
