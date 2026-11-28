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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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
        public final float scale;
        public final float maxLifetime;

        public final Vector3d prevPos = new Vector3d();
        public final Vector3d currPos = new Vector3d();
        public final Vector3d targetPos = new Vector3d();

        public final Quaterniond prevRot = new Quaterniond();
        public final Quaterniond currRot = new Quaterniond();
        public final Quaterniond targetRot = new Quaterniond();

        public float ageSeconds = 0.0f;
        public boolean sleeping = false;

        public ClientRigidBody(int id, BlockState state, double x, double y, double z,
                               double qx, double qy, double qz, double qw, float scale, float maxLifetime) {
            this.id = id;
            this.blockState = state;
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
        public final float maxAge;
        public float age = 0.0f;
        public boolean resting = false;

        public DebrisParticle(BlockState state, double x, double y, double z,
                              double vx, double vy, double vz,
                              float sx, float sy, float sz,
                              float uOff, float vOff, float uvSpan,
                              boolean isLeaf, float maxAge, Random rng) {
            this.state = state;
            this.material = MaterialPhysics.getProperties(state);
            this.prevPos.set(x, y, z);
            this.pos.set(x, y, z);
            this.vel.set(vx, vy, vz);
            this.rot.rotateXYZ(rng.nextDouble() * 6.28, rng.nextDouble() * 6.28, rng.nextDouble() * 6.28).normalize();
            this.prevRot.set(this.rot);
            double spinAmp = isLeaf ? 4.5 : 13.0;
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

    private static final Map<Integer, ClientRigidBody> RIGID_BODIES = new HashMap<>();
    private static final List<DebrisParticle> DEBRIS = new ArrayList<>(512);
    private static final List<DustParticle> DUST = new ArrayList<>(256);
    private static final List<WindStreak> WIND_STREAKS = new ArrayList<>(48);
    private static final Map<BlockPos, PlacementAnim> PLACEMENTS = new HashMap<>();
    private static final Map<BlockPos, SwayingFoliage> FOLIAGE = new HashMap<>();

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
        if (!PhysicsConfig.physicsEnabled || !PhysicsConfig.placementAnimation) {
            return;
        }
        BlockState state = Block.stateById(blockStateId);
        if (state.isAir()) {
            return;
        }
        Direction[] dirs = Direction.values();
        Direction face = (faceOrdinal >= 0 && faceOrdinal < dirs.length) ? dirs[faceOrdinal] : Direction.UP;
        PLACEMENTS.put(pos.immutable(), new PlacementAnim(pos, state, face));

        // Pequena nuvem de poeira de assentamento ao encaixar o bloco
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

        tickRigidBodies(dt);
        tickPlacements((float) dt);
        tickDebris(level, dt);
        tickDust(level, dt);
        tickWindEffects(level, player, dt);
        tickFoliageScanner(level, player);
    }

    private static void tickRigidBodies(double dt) {
        Iterator<ClientRigidBody> it = RIGID_BODIES.values().iterator();
        while (it.hasNext()) {
            ClientRigidBody b = it.next();
            b.prevPos.set(b.currPos);
            b.prevRot.set(b.currRot);

            // Suavizacao de rede sem teleporte: aproxima rapidamente do alvo do servidor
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

    private static void tickDebris(ClientLevel level, double dt) {
        double gravity = PhysicsConfig.getGravityAcceleration();
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        for (int i = DEBRIS.size() - 1; i >= 0; i--) {
            DebrisParticle p = DEBRIS.get(i);
            p.age += (float) dt;
            if (p.age >= p.maxAge) {
                DEBRIS.remove(i);
                continue;
            }

            p.prevPos.set(p.pos);
            p.prevRot.set(p.rot);

            Vector3d wind = WindManager.getWindVector(level, p.pos.x, p.pos.y, p.pos.z);

            if (p.resting) {
                // Vento forte pode levantar folhas, neve e fragmentos leves do chao novamente!
                if (wind.lengthSquared() * p.material.windSensitivity > 6.5) {
                    p.resting = false;
                    p.vel.add(wind.x * 0.25, 0.7 + RNG.nextDouble() * 0.6, wind.z * 0.25);
                } else {
                    continue;
                }
            }

            // Verifica agua para flutuabilidade de folhas e lascas de madeira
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
                    // Folha planando e oscilando suavemente com o vento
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

            // Movimenta com colisao eixo a eixo contra o terreno do Minecraft
            double radius = Math.max(p.sizeX, Math.max(p.sizeY, p.sizeZ)) * 0.45;
            double nextX = p.pos.x + p.vel.x * dt;
            double nextY = p.pos.y + p.vel.y * dt;
            double nextZ = p.pos.z + p.vel.z * dt;

            // Colisao Y (chao / teto)
            mpos.set(Math.floor(p.pos.x), Math.floor(nextY + (p.vel.y < 0 ? -radius : radius)), Math.floor(p.pos.z));
            if (isSolidAt(level, mpos)) {
                if (p.vel.y < 0) {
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

            // Colisao X
            mpos.set(Math.floor(nextX + (p.vel.x < 0 ? -radius : radius)), Math.floor(nextY), Math.floor(p.pos.z));
            if (isSolidAt(level, mpos)) {
                p.vel.x = -p.vel.x * Math.max(0.15, p.material.restitution * 0.55);
                nextX = p.pos.x;
            }

            // Colisao Z
            mpos.set(Math.floor(nextX), Math.floor(nextY), Math.floor(nextZ + (p.vel.z < 0 ? -radius : radius)));
            if (isSolidAt(level, mpos)) {
                p.vel.z = -p.vel.z * Math.max(0.15, p.material.restitution * 0.55);
                nextZ = p.pos.z;
            }

            p.pos.set(nextX, nextY, nextZ);

            // Integracao de rotacao 3D do fragmento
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

    private static void tickDust(ClientLevel level, double dt) {
        for (int i = DUST.size() - 1; i >= 0; i--) {
            DustParticle d = DUST.get(i);
            d.age += (float) dt;
            if (d.age >= d.maxAge) {
                DUST.remove(i);
                continue;
            }
            d.prevPos.set(d.pos);
            Vector3d wind = WindManager.getWindVector(level, d.pos.x, d.pos.y, d.pos.z);

            d.vel.x += (wind.x * 1.15 - d.vel.x) * 1.8 * dt;
            d.vel.z += (wind.z * 1.15 - d.vel.z) * 1.8 * dt;
            d.vel.y += (wind.y * 0.4 - 0.18 - d.vel.y) * 1.3 * dt;
            d.pos.fma(dt, d.vel);
        }
    }

    private static void tickWindEffects(ClientLevel level, LocalPlayer player, double dt) {
        float windPower = WindManager.getClientStrength() + WindManager.getClientGust();

        // Atualiza faixas visuais de corrente de vento ja existentes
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

        // Gera novas faixas visuais de vento para mostrar direcao e forca no ar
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

        // Poeira ambiente arrastada pelo vento em dias ventosos/tempestades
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

    /**
     * Scanner otimizado de vegetacao ao redor do jogador para balanco no vento e folhas soltas.
     */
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

        // Remove vegetacao distante ou quebrada periodicamente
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

        // Amostragem distribuida (zero travamento de FPS)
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
                // Para folhas, registra apenas blocos expostos ao ar para economizar desenho
                if (!isLeaves || level.getBlockState(mpos.below()).isAir() || level.getBlockState(mpos.above()).isAir()) {
                    BlockPos imm = mpos.immutable();
                    float phase = (imm.getX() * 0.37f + imm.getZ() * 0.43f + imm.getY() * 0.21f);
                    FOLIAGE.put(imm, new SwayingFoliage(imm, state, isLeaves, phase, clientTickCount));
                }
            }

            // Solta folhas e petalas reais planando com o vento!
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
                            true,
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

        double scaleFactor = PhysicsConfig.particleAmount * PhysicsConfig.physicsQuality.particleScale;
        double intensity = Math.max(0.5, Math.min(2.2, impactSpeed / 5.0));
        int debrisCount = (int) Math.round(props.baseDebrisCount * scaleFactor * intensity * (shattered ? 1.65 : 1.0));
        debrisCount = Math.max(1, Math.min(36, debrisCount));

        for (int i = 0; i < debrisCount; i++) {
            if (DEBRIS.size() >= maxTotal) {
                DEBRIS.remove(0);
            }

            float sx, sy, sz;
            boolean isLeaf = props.category == MaterialPhysics.MaterialCategory.LEAVES;

            if (props.category == MaterialPhysics.MaterialCategory.GLASS || props.category == MaterialPhysics.MaterialCategory.ICE) {
                // Estilhacos finos e pontiagudos de vidro ou gelo
                sx = 0.14f + RNG.nextFloat() * 0.14f;
                sy = 0.03f + RNG.nextFloat() * 0.03f;
                sz = 0.12f + RNG.nextFloat() * 0.14f;
            } else if (props.category == MaterialPhysics.MaterialCategory.WOOD) {
                // Lascas alongadas de madeira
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
                // Graos e blocos menores
                float g = 0.07f + RNG.nextFloat() * 0.08f;
                sx = g; sy = g; sz = g;
            } else {
                // Pedacos irregulares de pedra, terra, metal, etc.
                sx = 0.09f + RNG.nextFloat() * 0.12f;
                sy = 0.08f + RNG.nextFloat() * 0.11f;
                sz = 0.09f + RNG.nextFloat() * 0.12f;
            }

            double ox = (RNG.nextDouble() - 0.5) * 0.72;
            double oy = (RNG.nextDouble() - 0.5) * 0.72;
            double oz = (RNG.nextDouble() - 0.5) * 0.72;

            double spread = (shattered ? 5.2 : 3.2) * Math.min(1.6, intensity);
            double vx = ox * spread + (RNG.nextDouble() - 0.5) * spread * 0.75;
            double vy = (0.8 + RNG.nextDouble() * 2.4) * Math.min(1.5, intensity);
            double vz = oz * spread + (RNG.nextDouble() - 0.5) * spread * 0.75;

            float life = 3.2f + RNG.nextFloat() * 4.5f;
            DEBRIS.add(new DebrisParticle(
                    state,
                    x + ox * 0.5, y + oy * 0.5, z + oz * 0.5,
                    vx, vy, vz,
                    sx, sy, sz,
                    RNG.nextFloat() * 0.55f, RNG.nextFloat() * 0.55f, 0.35f + RNG.nextFloat() * 0.2f,
                    isLeaf,
                    life,
                    RNG
            ));
        }

        // Nuvem de poeira realista com a cor do material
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
        // Clareia suavemente para parecer poeira fina iluminada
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
