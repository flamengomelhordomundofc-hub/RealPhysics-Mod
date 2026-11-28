package com.realphysics.client;

import com.realphysics.config.PhysicsConfig;
import com.realphysics.network.PhysicsNetwork;
import com.realphysics.physics.MaterialPhysics;
import com.realphysics.wind.WindManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class ClientPhysicsManager {

    public static final class ClientRigidBody {
        public final int id;
        public final BlockState blockState;
        public final boolean isSlime;
        public final float scale;
        public final float maxLifetime;

        public final Vector3d prevPos = new Vector3d();
        public final Vector3d currPos = new Vector3d();
        public final Vector3d targetPos = new Vector3d();

        public final Quaterniond prevRot = new Quaterniond();
        public final Quaterniond currRot = new Quaterniond();
        public final Quaterniond targetRot = new Quaterniond();

        public float ageSeconds = 0.0f;
        public float squishEnergy = 0.0f;
        public boolean sleeping = false;

        public ClientRigidBody(int id, BlockState state, double x, double y, double z,
                               double qx, double qy, double qz, double qw, float scale, float maxLifetime) {
            this.id = id;
            this.blockState = state;
            MaterialPhysics.MaterialCategory cat = MaterialPhysics.getProperties(state).category;
            this.isSlime = (cat == MaterialPhysics.MaterialCategory.SLIME || cat == MaterialPhysics.MaterialCategory.HONEY);
            this.scale = scale;
            this.maxLifetime = maxLifetime;

            this.prevPos.set(x, y, z);
            this.currPos.set(x, y, z);
            this.targetPos.set(x, y, z);

            this.prevRot.set(qx, qy, qz, qw).normalize();
            this.currRot.set(this.prevRot);
            this.targetRot.set(this.prevRot);
        }

        public float getFadeScale() {
            float remaining = maxLifetime - ageSeconds;
            if (remaining >= 1.2f) {
                return scale;
            }
            if (remaining <= 0.0f) {
                return 0.0f;
            }
            float t = remaining / 1.2f;
            return scale * (t * t * (3.0f - 2.0f * t));
        }
    }

    public static final class DebrisParticle {
        public final BlockState state;
        public final MaterialPhysics.Properties material;
        public final Vector3d prevPos = new Vector3d();
        public final Vector3d pos = new Vector3d();
        public final Vector3d vel = new Vector3d();
        public final Quaterniond prevRot = new Quaterniond();
        public final Quaterniond rot = new Quaterniond();
        public final Vector3d angVel = new Vector3d();

        public final float sizeX, sizeY, sizeZ;
        public final float uvOffsetU, uvOffsetV, uvSpan;
        public final boolean isLeaf;
        public final boolean isSlime;
        public final float maxAge;
        public float age = 0.0f;
        public boolean resting = false;

        // Estado de adesao pegajosa para pedacos de Slime (paredes, tetos, chao e entidades!)
        public boolean stuck = false;
        public final Vector3d stuckNormal = new Vector3d(0, 1, 0);
        public BlockPos stuckBlockPos = null;
        public int stuckEntityId = -1;
        public final Vector3d stuckEntityOffset = new Vector3d();
        public float stuckTimer = 0.0f;
        public float squishAmount = 0.0f;

        public DebrisParticle(BlockState state, double x, double y, double z,
                              double vx, double vy, double vz,
                              float sx, float sy, float sz,
                              float uOff, float vOff, float uvSpan,
                              boolean isLeaf, boolean isSlime, float maxAge, Random rng) {
            this.state = state;
            this.material = MaterialPhysics.getProperties(state);
            this.prevPos.set(x, y, z);
            this.pos.set(x, y, z);
            this.vel.set(vx, vy, vz);
            this.rot.rotateXYZ(rng.nextDouble() * 6.28, rng.nextDouble() * 6.28, rng.nextDouble() * 6.28).normalize();
            this.prevRot.set(this.rot);
            double spinAmp = isLeaf ? 4.5 : (isSlime ? 8.0 : 13.0);
            this.angVel.set(
                    (rng.nextDouble() - 0.5) * spinAmp,
                    (rng.nextDouble() - 0.5) * spinAmp,
                    (rng.nextDouble() - 0.5) * spinAmp
            );
            this.sizeX = sx;
            this.sizeY = sy;
            this.sizeZ = sz;
            this.uvOffsetU = uOff;
            this.uvOffsetV = vOff;
            this.uvSpan = uvSpan;
            this.isLeaf = isLeaf;
            this.isSlime = isSlime;
            this.maxAge = maxAge;
        }
    }

    public static final class DustParticle {
        public final Vector3d prevPos = new Vector3d();
        public final Vector3d pos = new Vector3d();
        public final Vector3d vel = new Vector3d();
        public final float r, g, b;
        public final float startSize, endSize;
        public final float baseAlpha;
        public final float maxAge;
        public float age = 0.0f;

        public DustParticle(double x, double y, double z, double vx, double vy, double vz,
                            float r, float g, float b, float startSize, float endSize, float baseAlpha, float maxAge) {
            this.prevPos.set(x, y, z);
            this.pos.set(x, y, z);
            this.vel.set(vx, vy, vz);
            this.r = r;
            this.g = g;
            this.b = b;
            this.startSize = startSize;
            this.endSize = endSize;
            this.baseAlpha = baseAlpha;
            this.maxAge = maxAge;
        }
    }

    public static final class WindStreak {
        public final List<Vector3d> prevPoints = new ArrayList<>(6);
        public final List<Vector3d> points = new ArrayList<>(6);
        public final Vector3d headVel = new Vector3d();
        public float age = 0.0f;
        public final float maxAge;
        public final float width;
        public final float maxAlpha;

        public WindStreak(double x, double y, double z, Vector3d initVel, float width, float maxAlpha, float maxAge) {
            this.headVel.set(initVel);
            this.width = width;
            this.maxAlpha = maxAlpha;
            this.maxAge = maxAge;
            for (int i = 0; i < 6; i++) {
                Vector3d p = new Vector3d(x - initVel.x * i * 0.06, y - initVel.y * i * 0.06, z - initVel.z * i * 0.06);
                this.points.add(new Vector3d(p));
                this.prevPoints.add(new Vector3d(p));
            }
        }
    }

    public static final class PlacementAnim {
        public final BlockPos pos;
        public final BlockState state;
        public final Direction face;
        public float age = 0.0f;
        public final float duration = 0.28f;

        public PlacementAnim(BlockPos pos, BlockState state, Direction face) {
            this.pos = pos.immutable();
            this.state = state;
            this.face = face;
        }
    }

    public static final class SwayingFoliage {
        public final BlockPos pos;
        public final BlockState state;
        public final boolean isLeaves;
        public final float phaseOffset;
        public int refreshTick;

        public SwayingFoliage(BlockPos pos, BlockState state, boolean isLeaves, float phaseOffset, int refreshTick) {
            this.pos = pos.immutable();
            this.state = state;
            this.isLeaves = isLeaves;
            this.phaseOffset = phaseOffset;
            this.refreshTick = refreshTick;
        }
    }

    /**
     * Pendulo fisico 3D real para Luminarias (Lampiao e Lampiao das Almas) penduradas.
     */
    public static final class SwayingLantern {
        public final BlockPos pos;
        public BlockState state;
        public int chainLength;
        public final float phaseOffset;

        public float prevAngleX = 0.0f;
        public float angleX = 0.0f;
        public float velX = 0.0f;

        public float prevAngleZ = 0.0f;
        public float angleZ = 0.0f;
        public float velZ = 0.0f;

        public SwayingLantern(BlockPos pos, BlockState state, int chainLength, float phaseOffset) {
            this.pos = pos.immutable();
            this.state = state;
            this.chainLength = chainLength;
            this.phaseOffset = phaseOffset;
        }
    }

    private static final Map<Integer, ClientRigidBody> RIGID_BODIES = new HashMap<>();
    private static final List<DebrisParticle> DEBRIS = new ArrayList<>(512);
    private static final List<DustParticle> DUST = new ArrayList<>(256);
    private static final List<WindStreak> WIND_STREAKS = new ArrayList<>(48);
    private static final Map<BlockPos, PlacementAnim> PLACEMENTS = new HashMap<>();
    private static final Map<BlockPos, SwayingFoliage> FOLIAGE = new HashMap<>();
    private static final Map<BlockPos, SwayingLantern> LANTERNS = new HashMap<>();

    // Rastreio real da velocidade de caminhada do jogador no cliente
    private static final Vector3d PREV_PLAYER_POS = new Vector3d();
    private static final Vector3d PLAYER_WALK_VEL = new Vector3d();
    private static boolean hasPrevPlayerPos = false;

    private static final Random RNG = new Random();
    private static int clientTickCount = 0;

    // ============== CALLBACKS DE REDE ==============

    public static void handleSpawnBody(int id, int blockStateId, double x, double y, double z,
                                       double qx, double qy, double qz, double qw, float scale, float maxLifetime) {
        BlockState state = Block.stateById(blockStateId);
        if (state.isAir()) {
            return;
        }
        RIGID_BODIES.put(id, new ClientRigidBody(id, state, x, y, z, qx, qy, qz, qw, scale, maxLifetime));
    }

    public static void handleUpdateBodies(List<PhysicsNetwork.BodyStateEntry> entries) {
        for (int i = 0; i < entries.size(); i++) {
            PhysicsNetwork.BodyStateEntry e = entries.get(i);
            ClientRigidBody body = RIGID_BODIES.get(e.id);
            if (body != null) {
                double deltaSpeed = body.targetPos.distance(e.x, e.y, e.z);
                if (body.isSlime && deltaSpeed > 0.04) {
                    body.squishEnergy = Math.min(1.0f, body.squishEnergy + (float) deltaSpeed * 1.4f);
                }
                body.targetPos.set(e.x, e.y, e.z);
                body.targetRot.set(e.qx, e.qy, e.qz, e.qw).normalize();
                body.ageSeconds = e.ageSeconds;
                body.sleeping = e.sleeping;
            }
        }
    }

    public static void handleRemoveBodies(int[] ids) {
        for (int id : ids) {
            RIGID_BODIES.remove(id);
        }
    }

    public static void handleBlockImpact(int blockStateId, double x, double y, double z, float impactSpeed, boolean shattered) {
        if (!PhysicsConfig.physicsEnabled || PhysicsConfig.particleAmount <= 0.01) {
            return;
        }
        BlockState state = Block.stateById(blockStateId);
        if (state.isAir()) {
            return;
        }
        spawnImpactBurst(state, x, y, z, impactSpeed, shattered);
    }

    public static void handlePlacementAnim(BlockPos pos, int blockStateId, int faceOrdinal) {
        if (!PhysicsConfig.physicsEnabled) {
            return;
        }
        BlockState state = Block.stateById(blockStateId);
        if (state.isAir()) {
            return;
        }

        // Se o jogador pendurou uma luminaria, registra instantaneamente com um balanco inicial natural!
        if (isHangingLantern(state)) {
            BlockPos imm = pos.immutable();
            float phase = (imm.getX() * 0.53f + imm.getZ() * 0.67f + imm.getY() * 0.31f);
            SwayingLantern lantern = new SwayingLantern(imm, state, 0, phase);
            lantern.velX = (RNG.nextFloat() - 0.5f) * 2.2f;
            lantern.velZ = (RNG.nextFloat() - 0.5f) * 2.2f;
            LANTERNS.put(imm, lantern);
            return;
        }

        if (!PhysicsConfig.placementAnimation) {
            return;
        }
        Direction[] dirs = Direction.values();
        Direction face = (faceOrdinal >= 0 && faceOrdinal < dirs.length) ? dirs[faceOrdinal] : Direction.UP;
        PLACEMENTS.put(pos.immutable(), new PlacementAnim(pos, state, face));

        if (PhysicsConfig.particleAmount > 0.1) {
            spawnPlacementDust(state, pos);
        }
    }

    public static void handleClearAll() {
        RIGID_BODIES.clear();
        DEBRIS.clear();
        DUST.clear();
        WIND_STREAKS.clear();
        PLACEMENTS.clear();
        FOLIAGE.clear();
        LANTERNS.clear();
        hasPrevPlayerPos = false;
    }

    // ============== ACESSO PARA O RENDERIZADOR ==============

    public static Collection<ClientRigidBody> getRigidBodies() {
        return RIGID_BODIES.values();
    }

    public static List<DebrisParticle> getDebrisParticles() {
        return DEBRIS;
    }

    public static List<DustParticle> getDustParticles() {
        return DUST;
    }

    public static List<WindStreak> getWindStreaks() {
        return WIND_STREAKS;
    }

    public static Collection<PlacementAnim> getPlacementAnims() {
        return PLACEMENTS.values();
    }

    public static Collection<SwayingFoliage> getSwayingFoliage() {
        return FOLIAGE.values();
    }

    public static Collection<SwayingLantern> getSwayingLanterns() {
        return LANTERNS.values();
    }

    // ============== SIMULACAO POR TICK NO CLIENTE ==============

    public static void tickClient() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused() || mc.level == null || mc.player == null) {
            return;
        }

        WindManager.tickClient();
        if (!PhysicsConfig.physicsEnabled) {
            return;
        }

        clientTickCount++;
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        final double dt = 0.05;

        // Mede velocidade real de caminhada do jogador (funciona andando devagar ou correndo!)
        if (!hasPrevPlayerPos) {
            PREV_PLAYER_POS.set(player.getX(), player.getY(), player.getZ());
            PLAYER_WALK_VEL.zero();
            hasPrevPlayerPos = true;
        } else {
            PLAYER_WALK_VEL.set(
                    (player.getX() - PREV_PLAYER_POS.x) * 20.0,
                    (player.getY() - PREV_PLAYER_POS.y) * 20.0,
                    (player.getZ() - PREV_PLAYER_POS.z) * 20.0
            );
            if (PLAYER_WALK_VEL.lengthSquared() > 400.0) {
                PLAYER_WALK_VEL.zero(); // Ignora teleporte
            }
            PREV_PLAYER_POS.set(player.getX(), player.getY(), player.getZ());
        }

        tickRigidBodies(dt);
        tickPlacements((float) dt);
        tickDebris(level, player, dt);
        tickDust(level, player, dt);
        tickWindEffects(level, player, dt);
        tickFoliageScanner(level, player);
        tickLanterns(level, player, dt);
    }

    private static void tickRigidBodies(double dt) {
        Iterator<ClientRigidBody> it = RIGID_BODIES.values().iterator();
        while (it.hasNext()) {
            ClientRigidBody b = it.next();
            b.prevPos.set(b.currPos);
            b.prevRot.set(b.currRot);

            double distSq = b.currPos.distanceSquared(b.targetPos);
            if (distSq > 25.0) {
                b.currPos.set(b.targetPos);
                b.prevPos.set(b.targetPos);
                b.currRot.set(b.targetRot);
                b.prevRot.set(b.targetRot);
            } else {
                b.currPos.lerp(b.targetPos, 0.78);
                b.currRot.slerp(b.targetRot, 0.78).normalize();
            }

            if (b.squishEnergy > 0.0f) {
                b.squishEnergy = Math.max(0.0f, b.squishEnergy - (float) dt * 2.4f);
            }

            b.ageSeconds += (float) dt;
            if (b.ageSeconds > b.maxLifetime + 2.0f) {
                it.remove();
            }
        }
    }

    private static void tickPlacements(float dt) {
        Iterator<PlacementAnim> it = PLACEMENTS.values().iterator();
        while (it.hasNext()) {
            PlacementAnim anim = it.next();
            anim.age += dt;
            if (anim.age >= anim.duration) {
                it.remove();
            }
        }
    }

    private static void tickDebris(ClientLevel level, LocalPlayer player, double dt) {
        double gravity = PhysicsConfig.getGravityAcceleration();
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        // Coleta entidades vivas proximas para mover particulas ao andar e permitir slime se agarrar!
        List<LivingEntity> nearbyEntities = new ArrayList<>(8);
        nearbyEntities.add(player);
        for (Entity e : level.entitiesForRendering()) {
            if (e != player && e instanceof LivingEntity living && living.isAlive() && !living.isSpectator()) {
                if (living.distanceToSqr(player) <= 400.0) {
                    nearbyEntities.add(living);
                }
            }
        }

        double playerWalkSpeed = Math.sqrt(PLAYER_WALK_VEL.x * PLAYER_WALK_VEL.x + PLAYER_WALK_VEL.z * PLAYER_WALK_VEL.z);

        for (int i = DEBRIS.size() - 1; i >= 0; i--) {
            DebrisParticle p = DEBRIS.get(i);
            p.age += (float) dt;
            if (p.age >= p.maxAge) {
                DEBRIS.remove(i);
                continue;
            }

            p.prevPos.set(p.pos);
            p.prevRot.set(p.rot);
            if (p.squishAmount > 0.0f) {
                p.squishAmount = Math.max(0.0f, p.squishAmount - (float) dt * 2.2f);
            }

            // CASO A: Pedaco de Slime agarrado a um jogador ou mob!
            if (p.isSlime && p.stuckEntityId != -1) {
                Entity host = level.getEntity(p.stuckEntityId);
                p.stuckTimer += (float) dt;
                if (host == null || !host.isAlive() || p.stuckTimer > 3.6f) {
                    // Solta da entidade e cai no chao com leve velocidade
                    p.stuckEntityId = -1;
                    p.stuck = false;
                    p.vel.set((RNG.nextDouble() - 0.5) * 1.4, 0.35, (RNG.nextDouble() - 0.5) * 1.4);
                } else {
                    // Acompanha a entidade escorregando devagar para baixo
                    p.stuckEntityOffset.y -= 0.06 * dt;
                    p.pos.set(
                            host.getX() + p.stuckEntityOffset.x,
                            host.getY() + Math.max(0.12, p.stuckEntityOffset.y),
                            host.getZ() + p.stuckEntityOffset.z
                    );
                    continue;
                }
            }

            // CASO B: Interacao andando com o jogador e mobs (chuta/empurra qualquer particula ou slime agarra!)
            boolean kickedByWalk = false;
            for (int eIdx = 0; eIdx < nearbyEntities.size(); eIdx++) {
                LivingEntity ent = nearbyEntities.get(eIdx);
                double dx = p.pos.x - ent.getX();
                double dz = p.pos.z - ent.getZ();
                double horizSq = dx * dx + dz * dz;
                double bodyRadius = (ent == player) ? 0.92 : (ent.getBbWidth() * 0.75 + 0.35);

                if (horizSq < bodyRadius * bodyRadius
                        && p.pos.y >= ent.getY() - 0.18
                        && p.pos.y <= ent.getY() + ent.getBbHeight() + 0.18) {

                    double entVx = (ent == player) ? PLAYER_WALK_VEL.x : (ent.getX() - ent.xOld) * 20.0;
                    double entVz = (ent == player) ? PLAYER_WALK_VEL.z : (ent.getZ() - ent.zOld) * 20.0;
                    double entSpeed = (ent == player) ? playerWalkSpeed : Math.sqrt(entVx * entVx + entVz * entVz);

                    if (entSpeed > 0.28 || horizSq < 0.30) {
                        // Pedacos de slime grudentos se agarram na entidade quando ela passa por eles!
                        if (p.isSlime && !p.stuck && p.stuckTimer < 0.1f && RNG.nextFloat() < 0.38f) {
                            p.stuckEntityId = ent.getId();
                            p.stuck = true;
                            p.resting = false;
                            p.stuckTimer = 0.0f;
                            p.squishAmount = 1.0f;
                            double dLen = Math.max(0.15, Math.sqrt(horizSq));
                            double clingR = ent.getBbWidth() * 0.46;
                            p.stuckEntityOffset.set(
                                    (dx / dLen) * clingR,
                                    Math.max(0.18, Math.min(ent.getBbHeight() * 0.85, p.pos.y - ent.getY())),
                                    (dz / dLen) * clingR
                            );
                            kickedByWalk = true;
                            break;
                        }

                        // Qualquer outra particula (ou slime descolada): empurrada e chutada suavemente ao andar!
                        p.resting = false;
                        p.stuck = false;
                        p.stuckBlockPos = null;

                        double dist = Math.max(0.12, Math.sqrt(horizSq));
                        double nx = dx / dist;
                        double nz = dz / dist;

                        double kickForce = Math.max(1.8, entSpeed * 0.95);
                        p.vel.x += nx * kickForce * 0.72 + entVx * 0.48 + (RNG.nextDouble() - 0.5) * 0.7;
                        p.vel.y = Math.max(p.vel.y, 0.75 + Math.min(2.2, entSpeed * 0.32) + RNG.nextDouble() * 0.7);
                        p.vel.z += nz * kickForce * 0.72 + entVz * 0.48 + (RNG.nextDouble() - 0.5) * 0.7;

                        p.angVel.set(
                                (RNG.nextDouble() - 0.5) * 14.0,
                                (RNG.nextDouble() - 0.5) * 14.0,
                                (RNG.nextDouble() - 0.5) * 14.0
                        );
                        kickedByWalk = true;
                        break;
                    }
                }
            }
            if (p.isSlime && p.stuckEntityId != -1) {
                continue;
            }

            // CASO C: Pedaco de Slime grudado em parede, teto ou chao!
            if (p.isSlime && p.stuck && !kickedByWalk) {
                p.stuckTimer += (float) dt;
                if (p.stuckBlockPos == null || !isSolidAt(level, p.stuckBlockPos)) {
                    // O bloco onde a slime estava grudada foi quebrado -> cai!
                    p.stuck = false;
                    p.stuckBlockPos = null;
                } else {
                    if (Math.abs(p.stuckNormal.y) < 0.5) {
                        // Grudada na parede: escorre lentamente para baixo!
                        double oozeY = p.pos.y - 0.16 * dt;
                        mpos.set(Math.floor(p.pos.x - p.stuckNormal.x * 0.18), Math.floor(oozeY), Math.floor(p.pos.z - p.stuckNormal.z * 0.18));
                        if (isSolidAt(level, mpos)) {
                            p.pos.y = oozeY;
                            p.stuckBlockPos = mpos.immutable();
                        } else {
                            // Chegou na borda inferior da parede -> pinga!
                            p.stuck = false;
                            p.stuckBlockPos = null;
                            p.vel.set(p.stuckNormal.x * 0.3, -0.4, p.stuckNormal.z * 0.3);
                        }
                    } else if (p.stuckNormal.y < -0.5) {
                        // Grudada no teto: pende por alguns segundos e depois pinga no chao!
                        if (p.stuckTimer > 2.8f + p.uvOffsetU * 3.0f) {
                            p.stuck = false;
                            p.stuckBlockPos = null;
                            p.vel.set(0.0, -0.5, 0.0);
                        }
                    }
                    continue;
                }
            }

            Vector3d wind = WindManager.getWindVector(level, p.pos.x, p.pos.y, p.pos.z);

            if (p.resting && !kickedByWalk) {
                if (wind.lengthSquared() * p.material.windSensitivity > 6.5) {
                    p.resting = false;
                    p.vel.add(wind.x * 0.25, 0.7 + RNG.nextDouble() * 0.6, wind.z * 0.25);
                } else {
                    continue;
                }
            }

            // Flutuabilidade na agua
            mpos.set(Math.floor(p.pos.x), Math.floor(p.pos.y), Math.floor(p.pos.z));
            boolean inWater = false;
            if (level.isLoaded(mpos)) {
                FluidState fluid = level.getFluidState(mpos);
                if (!fluid.isEmpty() && fluid.is(FluidTags.WATER)) {
                    inWater = true;
                    if (p.material.density < 1.0) {
                        double waterTop = mpos.getY() + fluid.getHeight(level, mpos);
                        if (p.pos.y < waterTop) {
                            p.vel.y += (waterTop - p.pos.y) * 18.0 * dt;
                        }
                        p.vel.mul(0.86);
                    } else {
                        p.vel.y -= gravity * 0.35 * dt;
                        p.vel.mul(0.82);
                    }
                    var flow = fluid.getFlow(level, mpos);
                    p.vel.add(flow.x * 2.2 * dt, 0.0, flow.z * 2.2 * dt);
                }
            }

            if (!inWater) {
                if (p.isLeaf) {
                    double flutter = Math.sin(p.age * 6.5 + p.uvOffsetU * 10.0) * 1.4;
                    p.vel.y -= gravity * 0.16 * dt;
                    if (p.vel.y < -1.35) {
                        p.vel.y = -1.35;
                    }
                    p.vel.x += (wind.x * 1.45 + flutter * 0.35 - p.vel.x) * 2.4 * dt;
                    p.vel.z += (wind.z * 1.45 - flutter * 0.35 - p.vel.z) * 2.4 * dt;
                    p.vel.y += wind.y * 0.55 * dt;
                } else {
                    p.vel.y -= gravity * dt;
                    double windGain = p.material.windSensitivity * 0.75 * dt;
                    p.vel.x += (wind.x - p.vel.x) * Math.min(0.6, windGain);
                    p.vel.z += (wind.z - p.vel.z) * Math.min(0.6, windGain);
                    double drag = Math.max(0.0, 1.0 - (p.material.airDrag + 0.12) * dt);
                    p.vel.mul(drag);
                }
            }

            double radius = Math.max(p.sizeX, Math.max(p.sizeY, p.sizeZ)) * 0.45;
            double nextX = p.pos.x + p.vel.x * dt;
            double nextY = p.pos.y + p.vel.y * dt;
            double nextZ = p.pos.z + p.vel.z * dt;

            // Colisao Y (chao / teto)
            mpos.set(Math.floor(p.pos.x), Math.floor(nextY + (p.vel.y < 0 ? -radius : radius)), Math.floor(p.pos.z));
            if (isSolidAt(level, mpos)) {
                if (p.isSlime) {
                    // Slime gruda no teto ou achata no chao!
                    boolean hitCeiling = p.vel.y > 0;
                    nextY = hitCeiling ? (mpos.getY() - radius * 0.55) : (mpos.getY() + 1.0 + radius * 0.55);
                    p.stuck = true;
                    p.stuckBlockPos = mpos.immutable();
                    p.stuckNormal.set(0.0, hitCeiling ? -1.0 : 1.0, 0.0);
                    p.stuckTimer = 0.0f;
                    p.squishAmount = 1.0f;
                    p.vel.zero();
                    p.angVel.zero();
                    p.pos.set(nextX, nextY, nextZ);
                    continue;
                } else if (p.vel.y < 0) {
                    nextY = mpos.getY() + 1.0 + radius;
                    double bounce = p.isLeaf ? 0.05 : p.material.restitution * 0.65;
                    if (Math.abs(p.vel.y) > 1.2) {
                        p.vel.y = -p.vel.y * bounce;
                    } else {
                        p.vel.y = 0.0;
                    }
                    double fric = Math.max(0.25, 1.0 - p.material.dynamicFriction * 0.65);
                    p.vel.x *= fric;
                    p.vel.z *= fric;
                    p.angVel.mul(0.70);

                    if (p.vel.lengthSquared() < 0.04 && p.angVel.lengthSquared() < 0.12) {
                        p.vel.zero();
                        p.angVel.zero();
                        p.resting = true;
                    }
                } else {
                    nextY = mpos.getY() - radius;
                    p.vel.y = -p.vel.y * 0.2;
                }
            }

            // Colisao X (paredes)
            mpos.set(Math.floor(nextX + (p.vel.x < 0 ? -radius : radius)), Math.floor(nextY), Math.floor(p.pos.z));
            if (isSolidAt(level, mpos)) {
                if (p.isSlime) {
                    double sign = p.vel.x < 0 ? 1.0 : -1.0;
                    nextX = (sign > 0 ? mpos.getX() + 1.0 : mpos.getX()) + sign * radius * 0.55;
                    p.stuck = true;
                    p.stuckBlockPos = mpos.immutable();
                    p.stuckNormal.set(sign, 0.0, 0.0);
                    p.stuckTimer = 0.0f;
                    p.squishAmount = 1.0f;
                    p.vel.zero();
                    p.angVel.zero();
                    p.pos.set(nextX, nextY, nextZ);
                    continue;
                }
                p.vel.x = -p.vel.x * Math.max(0.15, p.material.restitution * 0.55);
                nextX = p.pos.x;
            }

            // Colisao Z (paredes)
            mpos.set(Math.floor(nextX), Math.floor(nextY), Math.floor(nextZ + (p.vel.z < 0 ? -radius : radius)));
            if (isSolidAt(level, mpos)) {
                if (p.isSlime) {
                    double sign = p.vel.z < 0 ? 1.0 : -1.0;
                    nextZ = (sign > 0 ? mpos.getZ() + 1.0 : mpos.getZ()) + sign * radius * 0.55;
                    p.stuck = true;
                    p.stuckBlockPos = mpos.immutable();
                    p.stuckNormal.set(0.0, 0.0, sign);
                    p.stuckTimer = 0.0f;
                    p.squishAmount = 1.0f;
                    p.vel.zero();
                    p.angVel.zero();
                    p.pos.set(nextX, nextY, nextZ);
                    continue;
                }
                p.vel.z = -p.vel.z * Math.max(0.15, p.material.restitution * 0.55);
                nextZ = p.pos.z;
            }

            p.pos.set(nextX, nextY, nextZ);

            if (!p.resting) {
                double halfDt = 0.5 * dt;
                double wx = p.angVel.x * halfDt;
                double wy = p.angVel.y * halfDt;
                double wz = p.angVel.z * halfDt;
                double qx = p.rot.x, qy = p.rot.y, qz = p.rot.z, qw = p.rot.w;
                p.rot.set(
                        qx + (wx * qw + wy * qz - wz * qy),
                        qy + (wy * qw + wz * qx - wx * qz),
                        qz + (wz * qw + wx * qy - wy * qx),
                        qw + (-wx * qx - wy * qy - wz * qz)
                ).normalize();
            }
        }
    }

    private static void tickDust(ClientLevel level, LocalPlayer player, double dt) {
        double walkSpeed = Math.sqrt(PLAYER_WALK_VEL.x * PLAYER_WALK_VEL.x + PLAYER_WALK_VEL.z * PLAYER_WALK_VEL.z);

        for (int i = DUST.size() - 1; i >= 0; i--) {
            DustParticle d = DUST.get(i);
            d.age += (float) dt;
            if (d.age >= d.maxAge) {
                DUST.remove(i);
                continue;
            }
            d.prevPos.set(d.pos);
            Vector3d wind = WindManager.getWindVector(level, d.pos.x, d.pos.y, d.pos.z);

            // Andar atraves de nuvens de poeira gera redemoinho e empurra a poeira para os lados!
            if (walkSpeed > 0.35) {
                double dx = d.pos.x - player.getX();
                double dy = d.pos.y - (player.getY() + 0.85);
                double dz = d.pos.z - player.getZ();
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq < 2.25 && distSq > 1e-4) {
                    double dist = Math.sqrt(distSq);
                    double push = (1.0 - dist / 1.5) * walkSpeed * 0.85;
                    d.vel.x += ((dx / dist) * push + PLAYER_WALK_VEL.x * 0.28) * 3.0 * dt;
                    d.vel.y += (0.45 + push * 0.25) * 2.0 * dt;
                    d.vel.z += ((dz / dist) * push + PLAYER_WALK_VEL.z * 0.28) * 3.0 * dt;
                }
            }

            d.vel.x += (wind.x * 1.15 - d.vel.x) * 1.8 * dt;
            d.vel.z += (wind.z * 1.15 - d.vel.z) * 1.8 * dt;
            d.vel.y += (wind.y * 0.4 - 0.18 - d.vel.y) * 1.3 * dt;
            d.pos.fma(dt, d.vel);
        }
    }

    /**
     * Descobre luminarias penduradas (Lampiao e Lampiao das Almas) e simula pendulo 3D ao vento + esbarroes.
     */
    private static void tickLanterns(ClientLevel level, LocalPlayer player, double dt) {
        // Varredura super rapida por secao de chunk a cada 12 ticks (0.6s)
        if (clientTickCount % 12 == 1) {
            int pChunkX = ((int) Math.floor(player.getX())) >> 4;
            int pChunkZ = ((int) Math.floor(player.getZ())) >> 4;
            int chunkRadius = Math.max(2, Math.min(4, PhysicsConfig.simulationDistance / 16));
            int minSection = level.getMinSection();

            BlockPos.MutableBlockPos checkAbove = new BlockPos.MutableBlockPos();

            for (int cx = pChunkX - chunkRadius; cx <= pChunkX + chunkRadius; cx++) {
                for (int cz = pChunkZ - chunkRadius; cz <= pChunkZ + chunkRadius; cz++) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) {
                        continue;
                    }
                    LevelChunkSection[] sections = chunk.getSections();
                    for (int sIdx = 0; sIdx < sections.length; sIdx++) {
                        LevelChunkSection section = sections[sIdx];
                        if (section == null || section.hasOnlyAir()) {
                            continue;
                        }
                        if (!section.maybeHas(s -> s.is(Blocks.LANTERN) || s.is(Blocks.SOUL_LANTERN))) {
                            continue;
                        }

                        int baseX = cx << 4;
                        int baseY = (minSection + sIdx) << 4;
                        int baseZ = cz << 4;

                        for (int lx = 0; lx < 16; lx++) {
                            for (int ly = 0; ly < 16; ly++) {
                                for (int lz = 0; lz < 16; lz++) {
                                    BlockState state = section.getBlockState(lx, ly, lz);
                                    if (!isHangingLantern(state)) {
                                        continue;
                                    }
                                    BlockPos pos = new BlockPos(baseX + lx, baseY + ly, baseZ + lz);
                                    if (!LANTERNS.containsKey(pos) && LANTERNS.size() < 260) {
                                        int chains = 0;
                                        for (int c = 1; c <= 4; c++) {
                                            checkAbove.set(pos.getX(), pos.getY() + c, pos.getZ());
                                            if (level.getBlockState(checkAbove).is(Blocks.CHAIN)) {
                                                chains++;
                                            } else {
                                                break;
                                            }
                                        }
                                        float phase = (pos.getX() * 0.53f + pos.getZ() * 0.67f + pos.getY() * 0.31f);
                                        LANTERNS.put(pos, new SwayingLantern(pos, state, chains, phase));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (LANTERNS.isEmpty()) {
            return;
        }

        double maxDist = Math.max(36.0, PhysicsConfig.simulationDistance + 12.0);
        double maxDistSq = maxDist * maxDist;
        double timeSec = WindManager.getClientTimeSeconds();
        double walkSpeed = Math.sqrt(PLAYER_WALK_VEL.x * PLAYER_WALK_VEL.x + PLAYER_WALK_VEL.z * PLAYER_WALK_VEL.z);

        Iterator<SwayingLantern> it = LANTERNS.values().iterator();
        while (it.hasNext()) {
            SwayingLantern l = it.next();
            double lx = l.pos.getX() + 0.5;
            double ly = l.pos.getY() + 0.45;
            double lz = l.pos.getZ() + 0.5;

            double pdx = lx - player.getX();
            double pdy = ly - (player.getY() + 1.0);
            double pdz = lz - player.getZ();
            if (pdx * pdx + pdy * pdy + pdz * pdz > maxDistSq || !level.isLoaded(l.pos)) {
                it.remove();
                continue;
            }

            BlockState current = level.getBlockState(l.pos);
            if (!isHangingLantern(current)) {
                it.remove();
                continue;
            }
            l.state = current;

            l.prevAngleX = l.angleX;
            l.prevAngleZ = l.angleZ;

            // Vento local + brisa organica (mesmo em varandas/alpendres tem uma pequena corrente de ar!)
            Vector3d wind = WindManager.getWindVector(level, lx, ly, lz);
            double windScale = PhysicsConfig.windIntensity;
            double draftMag = Math.max(0.22 * windScale, Math.sqrt(wind.x * wind.x + wind.z * wind.z));
            double dirX = (wind.lengthSquared() > 0.01) ? wind.x : WindManager.getClientDirX() * draftMag;
            double dirZ = (wind.lengthSquared() > 0.01) ? wind.z : WindManager.getClientDirZ() * draftMag;

            // Oscilacao natural das rajadas para a luminaria balancar de verdade (e nao ficar travada parada num angulo)
            double osc1 = 0.65 + 0.55 * Math.sin(timeSec * 2.15 + l.phaseOffset);
            double osc2 = 0.30 * Math.cos(timeSec * 3.45 + l.phaseOffset * 1.7);
            double perpOsc = 0.25 * Math.sin(timeSec * 2.85 + l.phaseOffset * 1.3);

            double fx = dirX * (osc1 + osc2) - dirZ * perpOsc;
            double fz = dirZ * (osc1 + osc2) + dirX * perpOsc;

            // Jogador andando/passando encostado na luminaria da um empurrao real no pendulo!
            if (walkSpeed > 0.25 && pdx * pdx + pdz * pdz < 0.72
                    && l.pos.getY() >= player.getY() - 0.1
                    && l.pos.getY() <= player.getY() + player.getBbHeight() + 0.2) {
                l.velZ += (float) (PLAYER_WALK_VEL.x * 0.65);
                l.velX -= (float) (PLAYER_WALK_VEL.z * 0.65);
            }

            // Equacao de pendulo fisico amortecido (2 substeps para estabilidade perfeita)
            float omegaSq = 24.0f / (1.0f + l.chainLength * 0.22f);
            float damping = 1.75f;
            float torqueGain = 2.65f * (1.0f + l.chainLength * 0.12f);
            float subDt = (float) (dt * 0.5);

            for (int step = 0; step < 2; step++) {
                // +angleZ balanca a base para +X; -angleX balanca a base para +Z
                float accZ = -omegaSq * l.angleZ - damping * l.velZ + (float) (fx * torqueGain);
                float accX = -omegaSq * l.angleX - damping * l.velX - (float) (fz * torqueGain);

                l.velZ += accZ * subDt;
                l.velX += accX * subDt;
                l.angleZ += l.velZ * subDt;
                l.angleX += l.velX * subDt;
            }

            // Limite angular realista (~42 graus em tempestades extremas)
            float maxTilt = 0.74f;
            l.angleX = Math.max(-maxTilt, Math.min(maxTilt, l.angleX));
            l.angleZ = Math.max(-maxTilt, Math.min(maxTilt, l.angleZ));
        }
    }

    private static boolean isHangingLantern(BlockState state) {
        return (state.is(Blocks.LANTERN) || state.is(Blocks.SOUL_LANTERN))
                && state.hasProperty(LanternBlock.HANGING)
                && state.getValue(LanternBlock.HANGING);
    }

    private static void tickWindEffects(ClientLevel level, LocalPlayer player, double dt) {
        float windPower = WindManager.getClientStrength() + WindManager.getClientGust();

        for (int i = WIND_STREAKS.size() - 1; i >= 0; i--) {
            WindStreak s = WIND_STREAKS.get(i);
            s.age += (float) dt;
            if (s.age >= s.maxAge) {
                WIND_STREAKS.remove(i);
                continue;
            }
            for (int k = s.points.size() - 1; k >= 1; k--) {
                s.prevPoints.get(k).set(s.points.get(k));
                s.points.get(k).lerp(s.points.get(k - 1), 0.72);
            }
            Vector3d head = s.points.get(0);
            s.prevPoints.get(0).set(head);

            Vector3d localWind = WindManager.getWindVector(level, head.x, head.y, head.z);
            double waveY = Math.sin(s.age * 4.5 + s.width * 20.0) * 0.45;
            s.headVel.lerp(new Vector3d(localWind.x * 1.85, localWind.y + waveY, localWind.z * 1.85), 0.25);
            head.fma(dt, s.headVel);
        }

        if (PhysicsConfig.windIntensity <= 0.05 || PhysicsConfig.particleAmount <= 0.05) {
            return;
        }

        int maxStreaks = switch (PhysicsConfig.physicsQuality) {
            case LOW -> 6;
            case MEDIUM -> 12;
            case HIGH -> 20;
            case ULTRA -> 30;
        };

        if (windPower > 0.45f && WIND_STREAKS.size() < maxStreaks) {
            float spawnChance = Math.min(0.65f, windPower * 0.14f);
            if (RNG.nextFloat() < spawnChance) {
                double rx = player.getX() + (RNG.nextDouble() - 0.5) * 34.0;
                double ry = player.getY() + (RNG.nextDouble() - 0.15) * 14.0;
                double rz = player.getZ() + (RNG.nextDouble() - 0.5) * 34.0;
                BlockPos bp = BlockPos.containing(rx, ry, rz);
                if (level.isLoaded(bp) && level.getBlockState(bp).isAir() && level.canSeeSky(bp)) {
                    Vector3d w = WindManager.getWindVector(level, rx, ry, rz);
                    if (w.lengthSquared() > 0.35) {
                        float width = 0.035f + Math.min(0.055f, windPower * 0.014f);
                        float alpha = Math.min(0.38f, 0.10f + windPower * 0.075f);
                        WIND_STREAKS.add(new WindStreak(rx, ry, rz, new Vector3d(w).mul(1.8), width, alpha, 1.4f + RNG.nextFloat() * 1.2f));
                    }
                }
            }
        }

        if (windPower > 0.9f && DUST.size() < PhysicsConfig.getEffectiveMaxParticles() / 3 && RNG.nextFloat() < Math.min(0.55f, windPower * 0.12f)) {
            double rx = player.getX() + (RNG.nextDouble() - 0.5) * 28.0;
            double rz = player.getZ() + (RNG.nextDouble() - 0.5) * 28.0;
            double ry = player.getY() + RNG.nextDouble() * 4.5;
            BlockPos bp = BlockPos.containing(rx, ry, rz);
            if (level.isLoaded(bp) && level.canSeeSky(bp) && level.getBlockState(bp).isAir()) {
                BlockState ground = level.getBlockState(bp.below());
                float r = 0.84f, g = 0.80f, b = 0.72f;
                if (ground.is(BlockTags.SAND)) {
                    r = 0.90f; g = 0.84f; b = 0.62f;
                } else if (ground.is(BlockTags.SNOW)) {
                    r = 0.95f; g = 0.97f; b = 1.0f;
                }
                Vector3d w = WindManager.getWindVector(level, rx, ry, rz);
                DUST.add(new DustParticle(
                        rx, ry, rz, w.x * 0.9, 0.12 + RNG.nextDouble() * 0.25, w.z * 0.9,
                        r, g, b, 0.18f, 0.65f, Math.min(0.28f, 0.08f + windPower * 0.045f), 2.0f + RNG.nextFloat() * 1.6f
                ));
            }
        }
    }

    private static void tickFoliageScanner(ClientLevel level, LocalPlayer player) {
        if (!PhysicsConfig.foliageWind || PhysicsConfig.windIntensity <= 0.05) {
            if (!FOLIAGE.isEmpty()) {
                FOLIAGE.clear();
            }
            return;
        }

        int scanRadius = PhysicsConfig.physicsQuality.foliageScanRadius;
        int maxTracked = switch (PhysicsConfig.physicsQuality) {
            case LOW -> 65;
            case MEDIUM -> 130;
            case HIGH -> 220;
            case ULTRA -> 340;
        };

        if (clientTickCount % 10 == 0) {
            double maxDistSq = (scanRadius + 4) * (scanRadius + 4);
            Iterator<SwayingFoliage> it = FOLIAGE.values().iterator();
            while (it.hasNext()) {
                SwayingFoliage f = it.next();
                double dx = f.pos.getX() + 0.5 - player.getX();
                double dy = f.pos.getY() + 0.5 - player.getY();
                double dz = f.pos.getZ() + 0.5 - player.getZ();
                if (dx * dx + dy * dy + dz * dz > maxDistSq
                        || !level.isLoaded(f.pos)
                        || !MaterialPhysics.isWindReactiveVegetation(level.getBlockState(f.pos))) {
                    it.remove();
                }
            }
        }

        int samplesPerTick = switch (PhysicsConfig.physicsQuality) {
            case LOW -> 14;
            case MEDIUM -> 28;
            case HIGH -> 48;
            case ULTRA -> 70;
        };

        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        int px = (int) Math.floor(player.getX());
        int py = (int) Math.floor(player.getY());
        int pz = (int) Math.floor(player.getZ());

        float windPower = WindManager.getClientStrength() + WindManager.getClientGust();

        for (int s = 0; s < samplesPerTick; s++) {
            int bx = px + RNG.nextInt(scanRadius * 2 + 1) - scanRadius;
            int by = py + RNG.nextInt(18) - 6;
            int bz = pz + RNG.nextInt(scanRadius * 2 + 1) - scanRadius;
            mpos.set(bx, by, bz);

            if (!level.isLoaded(mpos)) {
                continue;
            }
            BlockState state = level.getBlockState(mpos);
            if (!MaterialPhysics.isWindReactiveVegetation(state)) {
                continue;
            }

            boolean isLeaves = state.is(BlockTags.LEAVES);

            if (FOLIAGE.size() < maxTracked && !FOLIAGE.containsKey(mpos)) {
                if (!isLeaves || level.getBlockState(mpos.below()).isAir() || level.getBlockState(mpos.above()).isAir()) {
                    BlockPos imm = mpos.immutable();
                    float phase = (imm.getX() * 0.37f + imm.getZ() * 0.43f + imm.getY() * 0.21f);
                    FOLIAGE.put(imm, new SwayingFoliage(imm, state, isLeaves, phase, clientTickCount));
                }
            }

            if (isLeaves && windPower > 0.35f && DEBRIS.size() < PhysicsConfig.getEffectiveMaxParticles()) {
                float detachChance = Math.min(0.22f, 0.018f * windPower * (float) PhysicsConfig.particleAmount);
                if (RNG.nextFloat() < detachChance && level.getBlockState(mpos.below()).isAir()) {
                    Vector3d wind = WindManager.getWindVector(level, bx + 0.5, by, bz + 0.5);
                    DEBRIS.add(new DebrisParticle(
                            state,
                            bx + 0.15 + RNG.nextDouble() * 0.7,
                            by - 0.05,
                            bz + 0.15 + RNG.nextDouble() * 0.7,
                            wind.x * 0.45 + (RNG.nextDouble() - 0.5) * 0.4,
                            -0.25 - RNG.nextDouble() * 0.3,
                            wind.z * 0.45 + (RNG.nextDouble() - 0.5) * 0.4,
                            0.20f, 0.025f, 0.20f,
                            RNG.nextFloat() * 0.6f, RNG.nextFloat() * 0.6f, 0.35f,
                            true, false,
                            4.5f + RNG.nextFloat() * 3.5f,
                            RNG
                    ));
                }
            }
        }
    }

    // ============== GERADORES DE FRAGMENTOS E POEIRA ==============

    private static void spawnImpactBurst(BlockState state, double x, double y, double z, float impactSpeed, boolean shattered) {
        MaterialPhysics.Properties props = MaterialPhysics.getProperties(state);
        int maxTotal = PhysicsConfig.getEffectiveMaxParticles();

        boolean isSlime = (props.category == MaterialPhysics.MaterialCategory.SLIME
                || props.category == MaterialPhysics.MaterialCategory.HONEY);

        double scaleFactor = PhysicsConfig.particleAmount * PhysicsConfig.physicsQuality.particleScale;
        double intensity = Math.max(0.5, Math.min(2.2, impactSpeed / 5.0));
        int baseCount = isSlime ? 14 : props.baseDebrisCount;
        int debrisCount = (int) Math.round(baseCount * scaleFactor * intensity * (shattered ? 1.65 : 1.0));
        debrisCount = Math.max(1, Math.min(36, debrisCount));

        for (int i = 0; i < debrisCount; i++) {
            if (DEBRIS.size() >= maxTotal) {
                DEBRIS.remove(0);
            }

            float sx, sy, sz;
            boolean isLeaf = props.category == MaterialPhysics.MaterialCategory.LEAVES;

            if (isSlime) {
                // Gotas e pedacos gelatinosos de slime que voam para grudar em paredes/tetos/entidades!
                float blob = 0.11f + RNG.nextFloat() * 0.13f;
                sx = blob * (0.9f + RNG.nextFloat() * 0.35f);
                sy = blob * (0.85f + RNG.nextFloat() * 0.35f);
                sz = blob * (0.9f + RNG.nextFloat() * 0.35f);
            } else if (props.category == MaterialPhysics.MaterialCategory.GLASS || props.category == MaterialPhysics.MaterialCategory.ICE) {
                sx = 0.14f + RNG.nextFloat() * 0.14f;
                sy = 0.03f + RNG.nextFloat() * 0.03f;
                sz = 0.12f + RNG.nextFloat() * 0.14f;
            } else if (props.category == MaterialPhysics.MaterialCategory.WOOD) {
                sx = 0.20f + RNG.nextFloat() * 0.16f;
                sy = 0.06f + RNG.nextFloat() * 0.05f;
                sz = 0.06f + RNG.nextFloat() * 0.06f;
            } else if (isLeaf) {
                sx = 0.20f + RNG.nextFloat() * 0.10f;
                sy = 0.025f;
                sz = 0.20f + RNG.nextFloat() * 0.10f;
            } else if (props.category == MaterialPhysics.MaterialCategory.SAND
                    || props.category == MaterialPhysics.MaterialCategory.GRAVEL
                    || props.category == MaterialPhysics.MaterialCategory.SNOW) {
                float g = 0.07f + RNG.nextFloat() * 0.08f;
                sx = g; sy = g; sz = g;
            } else {
                sx = 0.09f + RNG.nextFloat() * 0.12f;
                sy = 0.08f + RNG.nextFloat() * 0.11f;
                sz = 0.09f + RNG.nextFloat() * 0.12f;
            }

            double ox = (RNG.nextDouble() - 0.5) * 0.72;
            double oy = (RNG.nextDouble() - 0.5) * 0.72;
            double oz = (RNG.nextDouble() - 0.5) * 0.72;

            double spread = (shattered ? 5.2 : (isSlime ? 4.8 : 3.2)) * Math.min(1.6, intensity);
            double vx = ox * spread + (RNG.nextDouble() - 0.5) * spread * 0.85;
            double vy = (isSlime ? 1.4 : 0.8) + RNG.nextDouble() * (isSlime ? 3.4 : 2.4) * Math.min(1.5, intensity);
            double vz = oz * spread + (RNG.nextDouble() - 0.5) * spread * 0.85;

            float life = isSlime ? (6.5f + RNG.nextFloat() * 5.5f) : (3.2f + RNG.nextFloat() * 4.5f);
            DEBRIS.add(new DebrisParticle(
                    state,
                    x + ox * 0.5, y + oy * 0.5, z + oz * 0.5,
                    vx, vy, vz,
                    sx, sy, sz,
                    RNG.nextFloat() * 0.55f, RNG.nextFloat() * 0.55f, 0.35f + RNG.nextFloat() * 0.2f,
                    isLeaf, isSlime,
                    life,
                    RNG
            ));
        }

        int dustCount = (int) Math.round(props.dustFactor * 6.0 * scaleFactor * Math.min(1.8, intensity));
        if (dustCount > 0) {
            float[] rgb = extractBlockTint(state, BlockPos.containing(x, y, z));
            int dustCap = Math.max(40, maxTotal / 2);
            for (int i = 0; i < dustCount; i++) {
                if (DUST.size() >= dustCap) {
                    DUST.remove(0);
                }
                double dx = (RNG.nextDouble() - 0.5) * 0.7;
                double dy = (RNG.nextDouble() - 0.5) * 0.5;
                double dz = (RNG.nextDouble() - 0.5) * 0.7;
                DUST.add(new DustParticle(
                        x + dx, y + dy, z + dz,
                        dx * 1.9 + (RNG.nextDouble() - 0.5) * 0.8,
                        0.45 + RNG.nextDouble() * 0.85,
                        dz * 1.9 + (RNG.nextDouble() - 0.5) * 0.8,
                        rgb[0], rgb[1], rgb[2],
                        0.20f + RNG.nextFloat() * 0.12f,
                        0.72f + RNG.nextFloat() * 0.45f,
                        0.36f * Math.min(1.2f, props.dustFactor),
                        1.2f + RNG.nextFloat() * 1.4f
                ));
            }
        }
    }

    private static void spawnPlacementDust(BlockState state, BlockPos pos) {
        float[] rgb = extractBlockTint(state, pos);
        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 0.08;
        double cz = pos.getZ() + 0.5;
        int count = Math.max(2, (int) Math.round(4 * PhysicsConfig.particleAmount));
        for (int i = 0; i < count; i++) {
            double ang = (Math.PI * 2.0 * i) / count + RNG.nextDouble() * 0.4;
            double speed = 0.65 + RNG.nextDouble() * 0.55;
            DUST.add(new DustParticle(
                    cx + Math.cos(ang) * 0.35, cy, cz + Math.sin(ang) * 0.35,
                    Math.cos(ang) * speed, 0.25 + RNG.nextDouble() * 0.2, Math.sin(ang) * speed,
                    rgb[0], rgb[1], rgb[2],
                    0.14f, 0.42f, 0.28f, 0.65f + RNG.nextFloat() * 0.35f
            ));
        }
    }

    public static float[] extractBlockTint(BlockState state, BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        int col = -1;
        if (mc.level != null) {
            col = mc.getBlockColors().getColor(state, mc.level, pos, 0);
            if (col == -1 || col == 0xFFFFFF) {
                col = state.getMapColor(mc.level, pos).col;
            }
        }
        if (col <= 0) {
            return new float[]{0.78f, 0.75f, 0.70f};
        }
        float r = ((col >> 16) & 0xFF) / 255.0f;
        float g = ((col >> 8) & 0xFF) / 255.0f;
        float b = (col & 0xFF) / 255.0f;
        return new float[]{
                Math.min(1.0f, r * 0.72f + 0.28f),
                Math.min(1.0f, g * 0.72f + 0.28f),
                Math.min(1.0f, b * 0.72f + 0.28f)
        };
    }

    private static boolean isSolidAt(ClientLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        BlockState s = level.getBlockState(pos);
        return !s.isAir() && s.blocksMotion();
    }
                                                            }
