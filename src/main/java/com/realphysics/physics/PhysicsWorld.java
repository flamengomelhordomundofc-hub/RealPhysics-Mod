package com.realphysics.physics;

import com.realphysics.config.PhysicsConfig;
import com.realphysics.network.PhysicsNetwork;
import com.realphysics.wind.WindManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public class PhysicsWorld {

    private static final Map<ResourceKey<Level>, PhysicsWorld> WORLDS = new HashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    private final List<RigidBody> bodies = new ArrayList<>();
    private final List<CollisionDetector.Contact> contacts = new ArrayList<>(256);
    private final Map<Long, List<RigidBody>> spatialGrid = new HashMap<>();
    private final Set<Long> testedPairs = new HashSet<>();

    private int tickCounter = 0;

    public static PhysicsWorld get(ServerLevel level) {
        return WORLDS.computeIfAbsent(level.dimension(), k -> new PhysicsWorld());
    }

    public static void unload(ServerLevel level) {
        WORLDS.remove(level.dimension());
    }

    public static void clearAllWorlds() {
        WORLDS.clear();
    }

    public List<RigidBody> getBodies() {
        return bodies;
    }

    public void clear(ServerLevel level) {
        if (!bodies.isEmpty()) {
            bodies.clear();
        }
        PhysicsNetwork.sendClearAll(level);
    }

    public RigidBody spawnBlockBody(
            ServerLevel level,
            BlockState state,
            Vector3d position,
            double scale,
            Vector3d initialVelocity,
            Vector3d initialAngularVelocity
    ) {
        if (!PhysicsConfig.physicsEnabled || state == null || state.isAir()) {
            return null;
        }

        // Garante respeito rigoroso ao limite configurado de objetos fisicos
        enforceBodyLimit(level);

        int id = NEXT_ID.getAndIncrement();
        RigidBody body = new RigidBody(id, state, position, scale);
        if (initialVelocity != null) {
            body.velocity.set(initialVelocity);
        }
        if (initialAngularVelocity != null) {
            body.angularVelocity.set(initialAngularVelocity);
        }

        // Pequena rotacao inicial natural para evitar quedas roboticas perfeitamente verticais
        if (scale < 0.99) {
            double rx = (level.random.nextDouble() - 0.5) * 0.4;
            double ry = (level.random.nextDouble() - 0.5) * 0.6;
            double rz = (level.random.nextDouble() - 0.5) * 0.4;
            body.orientation.rotateXYZ(rx, ry, rz).normalize();
            body.prevOrientation.set(body.orientation);
            body.updateDerivedData();
        }

        bodies.add(body);
        PhysicsNetwork.sendSpawnBody(level, body);
        return body;
    }

    private void enforceBodyLimit(ServerLevel level) {
        int limit = Math.max(10, PhysicsConfig.maxPhysicsBodies);
        if (bodies.size() < limit) {
            return;
        }

        int toRemoveCount = (bodies.size() - limit) + 1;
        int[] removedIds = new int[toRemoveCount];
        int removedIdx = 0;

        for (int k = 0; k < toRemoveCount && !bodies.isEmpty(); k++) {
            // Prioriza remover o objeto dormindo mais antigo; se nenhum estiver dormindo, remove o mais antigo
            int victimIndex = 0;
            double bestScore = -1.0;
            for (int i = 0; i < bodies.size(); i++) {
                RigidBody b = bodies.get(i);
                double score = b.ageSeconds + (b.sleeping ? 100.0 : 0.0) + (b.scale < 0.9 ? 25.0 : 0.0);
                if (score > bestScore) {
                    bestScore = score;
                    victimIndex = i;
                }
            }
            RigidBody victim = bodies.remove(victimIndex);
            removedIds[removedIdx++] = victim.id;
        }

        if (removedIdx > 0) {
            int[] trimmed = removedIds;
            if (removedIdx != removedIds.length) {
                trimmed = new int[removedIdx];
                System.arraycopy(removedIds, 0, trimmed, 0, removedIdx);
            }
            PhysicsNetwork.sendRemoveBodies(level, trimmed);
        }
    }

    public void wakeBodiesNear(BlockPos pos, double radius) {
        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 0.5;
        double cz = pos.getZ() + 0.5;
        double radSq = radius * radius;

        for (int i = 0; i < bodies.size(); i++) {
            RigidBody body = bodies.get(i);
            double dx = body.position.x - cx;
            double dy = body.position.y - cy;
            double dz = body.position.z - cz;
            if (dx * dx + dy * dy + dz * dz <= radSq) {
                body.wakeUp();
            }
        }
    }

    public void applyExplosion(ServerLevel level, double cx, double cy, double cz, float radius) {
        if (!PhysicsConfig.physicsEnabled) {
            return;
        }
        double effectRadius = Math.max(3.5, radius * 2.8);
        double effectRadSq = effectRadius * effectRadius;

        for (int i = 0; i < bodies.size(); i++) {
            RigidBody body = bodies.get(i);
            double dx = body.position.x - cx;
            double dy = (body.position.y - cy) + 0.45;
            double dz = body.position.z - cz;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > effectRadSq || distSq < 1e-6) {
                continue;
            }

            double dist = Math.sqrt(distSq);
            double falloff = 1.0 - (dist / effectRadius);
            double impulseMag = falloff * falloff * radius * 9.5;

            Vector3d impulse = new Vector3d(dx / dist, (dy / dist) + 0.38, dz / dist).normalize().mul(impulseMag);
            Vector3d hitOffset = new Vector3d(
                    (level.random.nextDouble() - 0.5) * 0.4,
                    (level.random.nextDouble() - 0.5) * 0.4,
                    (level.random.nextDouble() - 0.5) * 0.4
            );
            body.wakeUp();
            body.applyImpulse(impulse, hitOffset);
        }
    }

    public void tick(ServerLevel level) {
        tickCounter++;
        if (!PhysicsConfig.physicsEnabled) {
            return;
        }

        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) {
            return;
        }

        // Vento influencia itens caidos leves ao ar livre a cada 2 ticks
        if (tickCounter % 2 == 0 && PhysicsConfig.windIntensity > 0.05) {
            applyWindToDroppedItems(level, players);
        }

        if (bodies.isEmpty()) {
            return;
        }

        final double tickDt = 0.05; // 20 TPS do Minecraft
        final int substeps = PhysicsConfig.physicsQuality.substeps;
        final double subDt = tickDt / substeps;
        final int solverIterations = PhysicsConfig.physicsQuality.solverIterations;
        final double simDist = PhysicsConfig.simulationDistance;
        final double simDistSq = simDist * simDist;
        final double despawnDistSq = (simDist * 2.2) * (simDist * 2.2);

        List<RigidBody> activeBodies = new ArrayList<>(bodies.size());
        List<Integer> removedIds = new ArrayList<>();

        // 1. Filtra por distancia do jogador e tempo de vida
        for (int i = bodies.size() - 1; i >= 0; i--) {
            RigidBody body = bodies.get(i);
            body.ageSeconds += tickDt;
            body.lastImpactSpeed = 0.0;

            double minDistSq = Double.MAX_VALUE;
            for (int p = 0; p < players.size(); p++) {
                ServerPlayer player = players.get(p);
                double dx = body.position.x - player.getX();
                double dy = body.position.y - player.getY();
                double dz = body.position.z - player.getZ();
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq < minDistSq) {
                    minDistSq = dSq;
                }
            }

            if (!body.alive
                    || body.ageSeconds >= body.maxLifetimeSeconds
                    || body.position.y < level.getMinBuildHeight() - 32
                    || minDistSq > despawnDistSq) {
                removedIds.add(body.id);
                bodies.remove(i);
                continue;
            }

            if (minDistSq <= simDistSq) {
                body.savePreviousState();
                activeBodies.add(body);
            }
        }

        if (!activeBodies.isEmpty()) {
            // 2. Interacao com entidades (jogadores e mobs podem empurrar blocos e sofrer impacto)
            interactWithEntities(level, activeBodies);

            // 3. Substeps fisicos de alta precisao
            for (int step = 0; step < substeps; step++) {
                stepSimulation(level, activeBodies, subDt, solverIterations);
            }

            // 4. Efeitos pos-impacto (sons, poeira, estilhacamento de vidro/gelo) e atualizacao de sono
            for (int i = activeBodies.size() - 1; i >= 0; i--) {
                RigidBody body = activeBodies.get(i);
                handleImpactEffects(level, body);
                body.updateSleepState(tickDt);
                if (!body.alive) {
                    removedIds.add(body.id);
                    bodies.remove(body);
                }
            }
        }

        // 5. Sincronizacao de rede eficiente (apenas objetos alterados/ativos)
        if (!removedIds.isEmpty()) {
            int[] arr = new int[removedIds.size()];
            for (int i = 0; i < removedIds.size(); i++) {
                arr[i] = removedIds.get(i);
            }
            PhysicsNetwork.sendRemoveBodies(level, arr);
        }

        List<RigidBody> dirtyList = new ArrayList<>();
        for (int i = 0; i < activeBodies.size(); i++) {
            RigidBody b = activeBodies.get(i);
            if (b.alive && b.dirtyNetwork) {
                dirtyList.add(b);
                b.dirtyNetwork = false;
            }
        }
        if (!dirtyList.isEmpty()) {
            PhysicsNetwork.sendUpdateBodies(level, dirtyList);
        }
    }

    private void stepSimulation(ServerLevel level, List<RigidBody> activeBodies, double dt, int solverIterations) {
        double gravity = PhysicsConfig.getGravityAcceleration();

        // Fase A: Forcas externas (Gravidade, Agua, Vento) e integracao de velocidades
        for (int i = 0; i < activeBodies.size(); i++) {
            RigidBody body = activeBodies.get(i);
            body.onGround = false;
            body.inWater = false;

            if (body.sleeping) {
                continue;
            }

            // Gravidade
            body.applyForce(0.0, -body.mass * gravity, 0.0);

            // Agua: flutuabilidade de Arquimedes + correnteza + torque suave
            if (PhysicsConfig.waterInteraction) {
                applyFluidForces(level, body, gravity);
            }

            // Vento dinamico
            if (PhysicsConfig.windIntensity > 0.01) {
                applyWindForce(level, body);
            }

            body.integrateVelocities(dt);
        }

        // Fase B: Integracao de posicoes e rotacoes
        for (int i = 0; i < activeBodies.size(); i++) {
            RigidBody body = activeBodies.get(i);
            if (!body.sleeping) {
                body.integratePositions(dt);
            }
        }

        // Fase C: Deteccao de colisoes (Terreno + Corpo vs Corpo via grade espacial)
        contacts.clear();
        spatialGrid.clear();
        testedPairs.clear();

        for (int i = 0; i < activeBodies.size(); i++) {
            RigidBody body = activeBodies.get(i);
            if (!body.sleeping) {
                CollisionDetector.collideBodyWithWorld(level, body, contacts);
            }

            int gx0 = (int) Math.floor(body.minX * 0.5);
            int gx1 = (int) Math.floor(body.maxX * 0.5);
            int gy0 = (int) Math.floor(body.minY * 0.5);
            int gy1 = (int) Math.floor(body.maxY * 0.5);
            int gz0 = (int) Math.floor(body.minZ * 0.5);
            int gz1 = (int) Math.floor(body.maxZ * 0.5);

            for (int gx = gx0; gx <= gx1; gx++) {
                for (int gy = gy0; gy <= gy1; gy++) {
                    for (int gz = gz0; gz <= gz1; gz++) {
                        long cellKey = packCell(gx, gy, gz);
                        List<RigidBody> cell = spatialGrid.computeIfAbsent(cellKey, k -> new ArrayList<>(4));
                        for (int j = 0; j < cell.size(); j++) {
                            RigidBody other = cell.get(j);
                            if (body.sleeping && other.sleeping) {
                                continue;
                            }
                            long pairKey = packPair(body.id, other.id);
                            if (testedPairs.add(pairKey)) {
                                CollisionDetector.collideBodyWithBody(body, other, contacts);
                            }
                        }
                        cell.add(body);
                    }
                }
            }
        }

        if (contacts.isEmpty()) {
            return;
        }

        // Fase D: Resolucao iterativa de impulsos (Normal + Atrito de Coulomb em 2 eixos)
        for (int iter = 0; iter < solverIterations; iter++) {
            for (int i = 0; i < contacts.size(); i++) {
                solveContactImpulse(contacts.get(i), iter == 0);
            }
        }

        // Fase E: Estabilizacao posicional (impede afundamento em pisos e pilhas)
        for (int i = 0; i < contacts.size(); i++) {
            resolvePenetration(contacts.get(i));
        }

        // Atualiza dados derivados apos correcoes posicionais
        for (int i = 0; i < activeBodies.size(); i++) {
            RigidBody body = activeBodies.get(i);
            if (!body.sleeping) {
                body.updateDerivedData();
            }
        }
    }

    private void solveContactImpulse(CollisionDetector.Contact c, boolean recordImpact) {
        RigidBody a = c.bodyA;
        RigidBody b = c.bodyB;

        // Se colidiu com um corpo dormindo com energia significativa, acorda-o
        if (b != null && b.sleeping && a.velocity.lengthSquared() > 0.15) {
            b.wakeUp();
        } else if (b != null && a.sleeping && b.velocity.lengthSquared() > 0.15) {
            a.wakeUp();
        }

        if (c.normal.y > 0.45) {
            a.onGround = true;
        }
        if (b != null && c.normal.y < -0.45) {
            b.onGround = true;
        }

        Vector3d rA = new Vector3d(c.point).sub(a.position);
        Vector3d vA = new Vector3d();
        a.getPointVelocity(rA, vA);

        Vector3d rB = null;
        Vector3d vRel = new Vector3d(vA);

        if (b != null) {
            rB = new Vector3d(c.point).sub(b.position);
            Vector3d vB = new Vector3d();
            b.getPointVelocity(rB, vB);
            vRel.sub(vB);
        }

        double velAlongNormal = vRel.dot(c.normal);
        if (velAlongNormal > 0.0) {
            return; // Ja estao se afastando
        }

        if (recordImpact) {
            double impactSpeed = -velAlongNormal;
            if (impactSpeed > a.lastImpactSpeed) {
                a.lastImpactSpeed = impactSpeed;
            }
            if (b != null && impactSpeed > b.lastImpactSpeed) {
                b.lastImpactSpeed = impactSpeed;
            }
        }

        // Restituicao (quique) desligada em micro-impactos para empilhamento silencioso e firme
        double e = (-velAlongNormal > 1.25) ? c.restitution : 0.0;

        double invMassSum = a.invMass + a.getAngularFactor(rA, c.normal);
        if (b != null) {
            invMassSum += b.invMass + b.getAngularFactor(rB, c.normal);
        }
        if (invMassSum <= 1e-8) {
            return;
        }

        double jn = -(1.0 + e) * velAlongNormal / invMassSum;
        if (jn < 0.0) {
            jn = 0.0;
        }

        Vector3d normalImpulse = new Vector3d(c.normal).mul(jn);
        a.applyImpulse(normalImpulse, rA);
        if (b != null) {
            Vector3d negImp = new Vector3d(normalImpulse).negate();
            b.applyImpulse(negImp, rB);
        }

        // Recalcula velocidade relativa para impulso de atrito tangencial
        a.getPointVelocity(rA, vA);
        vRel.set(vA);
        if (b != null) {
            Vector3d vB = new Vector3d();
            b.getPointVelocity(rB, vB);
            vRel.sub(vB);
        }

        Vector3d tangent = new Vector3d(vRel).fma(-vRel.dot(c.normal), c.normal);
        double tLenSq = tangent.lengthSquared();
        if (tLenSq < 1e-7) {
            return;
        }
        tangent.mul(1.0 / Math.sqrt(tLenSq));

        double invMassT = a.invMass + a.getAngularFactor(rA, tangent);
        if (b != null) {
            invMassT += b.invMass + b.getAngularFactor(rB, tangent);
        }
        if (invMassT <= 1e-8) {
            return;
        }

        double jt = -vRel.dot(tangent) / invMassT;
        double maxFriction = jn * c.friction;
        jt = Math.max(-maxFriction, Math.min(maxFriction, jt));

        Vector3d frictionImpulse = new Vector3d(tangent).mul(jt);
        a.applyImpulse(frictionImpulse, rA);
        if (b != null) {
            Vector3d negFric = new Vector3d(frictionImpulse).negate();
            b.applyImpulse(negFric, rB);
        }
    }

    private void resolvePenetration(CollisionDetector.Contact c) {
        final double slop = 0.004;
        final double percent = 0.42;

        double depth = c.penetration - slop;
        if (depth <= 0.0) {
            return;
        }

        RigidBody a = c.bodyA;
        RigidBody b = c.bodyB;

        double invMassA = a.sleeping ? 0.0 : a.invMass;
        double invMassB = (b == null || b.sleeping) ? 0.0 : b.invMass;
        double invSum = invMassA + invMassB;
        if (invSum <= 1e-8) {
            return;
        }

        double corrMag = (depth / invSum) * percent;
        if (!a.sleeping) {
            a.position.fma(corrMag * invMassA, c.normal);
        }
        if (b != null && !b.sleeping) {
            b.position.fma(-corrMag * invMassB, c.normal);
        }
    }

    private void applyFluidForces(ServerLevel level, RigidBody body, double gravity) {
        BlockPos pos = BlockPos.containing(body.position.x, body.position.y, body.position.z);
        if (!level.isLoaded(pos)) {
            return;
        }

        FluidState fluid = level.getFluidState(pos);
        if (fluid.isEmpty()) {
            // Verifica ligeiramente abaixo do centro para objetos flutuando na superficie
            BlockPos lowerPos = BlockPos.containing(body.position.x, body.minY + 0.12, body.position.z);
            if (level.isLoaded(lowerPos)) {
                fluid = level.getFluidState(lowerPos);
                if (!fluid.isEmpty()) {
                    pos = lowerPos;
                }
            }
        }
        if (fluid.isEmpty()) {
            return;
        }

        boolean isWater = fluid.is(FluidTags.WATER);
        boolean isLava = fluid.is(FluidTags.LAVA);
        if (!isWater && !isLava) {
            return;
        }

        body.inWater = true;
        double fluidSurfaceY = pos.getY() + fluid.getHeight(level, pos);
        double bodyHeight = Math.max(0.2, body.maxY - body.minY);
        double submergedDepth = Math.max(0.0, Math.min(bodyHeight, fluidSurfaceY - body.minY));
        double submergedFrac = submergedDepth / bodyHeight;

        if (submergedFrac <= 0.01) {
            return;
        }

        // Principio de Arquimedes: densidade da agua = 1.0, lava = 1.8
        double fluidDensity = isLava ? 1.8 : 1.02;
        double buoyancyRatio = fluidDensity / Math.max(0.25, body.material.density);
        double buoyancyForce = body.mass * gravity * Math.min(2.4, buoyancyRatio) * submergedFrac;
        body.applyForce(0.0, buoyancyForce, 0.0);

        // Torque estabilizador suave na superficie da agua
        body.angularVelocity.mul(0.96);

        // Correnteza real da agua do Minecraft
        Vec3 flow = fluid.getFlow(level, pos);
        if (flow.lengthSqr() > 1e-4) {
            double flowStrength = (isLava ? 4.0 : 8.5) * submergedFrac * Math.max(0.4, 1.4 / body.material.density);
            Vector3d flowForce = new Vector3d(flow.x * flowStrength, flow.y * flowStrength * 0.5, flow.z * flowStrength);
            Vector3d pushPt = new Vector3d(body.position.x, body.position.y + 0.12 * body.scale, body.position.z);
            body.applyForceAtWorldPoint(flowForce, pushPt);
        }
    }

    private void applyWindForce(ServerLevel level, RigidBody body) {
        Vector3d wind = WindManager.getWindVector(level, body.position.x, body.position.y, body.position.z);
        double windSq = wind.lengthSquared();
        if (windSq < 0.04) {
            return;
        }

        double sensitivity = body.material.windSensitivity * (body.inWater ? 0.25 : 1.0);
        // Velocidade relativa do vento em relacao ao objeto
        double rvx = wind.x - body.velocity.x;
        double rvy = wind.y - body.velocity.y;
        double rvz = wind.z - body.velocity.z;

        double areaFactor = body.scale * body.scale;
        double coeff = 0.55 * sensitivity * areaFactor;

        Vector3d force = new Vector3d(rvx * coeff, rvy * coeff * 0.35, rvz * coeff);
        // Aplica ligeiramente acima do centro para fazer objetos leves tombarem em rajadas fortes
        Vector3d appPoint = new Vector3d(
                body.position.x,
                body.position.y + body.halfExtents.y * 0.28,
                body.position.z
        );
        body.applyForceAtWorldPoint(force, appPoint);
    }

    private void interactWithEntities(ServerLevel level, List<RigidBody> activeBodies) {
        for (int i = 0; i < activeBodies.size(); i++) {
            RigidBody body = activeBodies.get(i);
            AABB searchBox = new AABB(
                    body.minX - 0.18, body.minY - 0.12, body.minZ - 0.18,
                    body.maxX + 0.18, body.maxY + 0.18, body.maxZ + 0.18
            );

            List<Entity> nearby = level.getEntities((Entity) null, searchBox, e -> e.isAlive() && !e.isSpectator());
            for (int eIdx = 0; eIdx < nearby.size(); eIdx++) {
                Entity entity = nearby.get(eIdx);
                if (entity instanceof ItemEntity) {
                    continue;
                }

                AABB eb = entity.getBoundingBox();
                double ex = 0.5 * (eb.minX + eb.maxX);
                double ey = 0.5 * (eb.minY + eb.maxY);
                double ez = 0.5 * (eb.minZ + eb.maxZ);

                double dx = body.position.x - ex;
                double dy = body.position.y - ey;
                double dz = body.position.z - ez;
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq < 1e-5) {
                    dx = 0.1;
                    distSq = 0.01;
                }
                double dist = Math.sqrt(distSq);
                double nx = dx / dist;
                double ny = dy / dist;
                double nz = dz / dist;

                Vec3 entVel = entity.getDeltaMovement();
                double entSpeed = entVel.length();

                // Jogador ou mob empurrando o bloco fisico
                double pushPower = Math.max(0.65, entSpeed * 6.5) * Math.min(2.2, 1.4 / Math.max(0.35, body.mass));
                Vector3d pushImpulse = new Vector3d(
                        (nx * 0.7 + entVel.x * 3.0) * pushPower * body.mass,
                        Math.max(0.15, ny * 0.4) * pushPower * body.mass * 0.45,
                        (nz * 0.7 + entVel.z * 3.0) * pushPower * body.mass
                );
                Vector3d hitOffset = new Vector3d(-nx * body.halfExtents.x * 0.5, 0.15 * body.scale, -nz * body.halfExtents.z * 0.5);
                body.wakeUp();
                body.applyImpulse(pushImpulse, hitOffset);

                // Bloco pesado caindo rapido sobre uma entidade viva causa impacto e recuo real
                if (entity instanceof LivingEntity living) {
                    double relSpeedY = -body.velocity.y;
                    double bodySpeed = body.velocity.length();
                    if (bodySpeed > 4.2 && body.mass > 0.7) {
                        double knock = Math.min(0.85, (bodySpeed * body.mass) * 0.045);
                        living.setDeltaMovement(entVel.add(-nx * knock, 0.18, -nz * knock));
                        living.hurtMarked = true;

                        if (relSpeedY > 6.0 && body.scale >= 0.75) {
                            float dmg = (float) Math.min(8.0, (relSpeedY - 5.0) * body.material.density * 0.35);
                            if (dmg >= 1.0f) {
                                living.hurt(level.damageSources().flyIntoWall(), dmg);
                            }
                        }
                    }
                }
            }
        }
    }

    private void handleImpactEffects(ServerLevel level, RigidBody body) {
        double speed = body.lastImpactSpeed;
        if (speed < 3.4) {
            return;
        }

        boolean shattered = false;
        if (body.material.shatters && speed > 6.2) {
            shattered = true;
            body.alive = false;
        }

        SoundType soundType = body.blockState.getSoundType();
        float vol = (float) Math.min(1.0, (speed / 12.0) * soundType.getVolume() * (0.5 + 0.5 * body.scale));
        float pitch = soundType.getPitch() * (0.85f + level.random.nextFloat() * 0.3f);

        level.playSound(
                null,
                body.position.x,
                body.position.y,
                body.position.z,
                shattered ? soundType.getBreakSound() : soundType.getFallSound(),
                SoundSource.BLOCKS,
                vol,
                pitch
        );

        PhysicsNetwork.sendBlockImpact(
                level,
                body.blockState,
                body.position.x,
                body.position.y,
                body.position.z,
                speed,
                shattered
        );
    }

    private void applyWindToDroppedItems(ServerLevel level, List<ServerPlayer> players) {
        double radius = Math.min(32.0, PhysicsConfig.simulationDistance * 0.7);
        for (int p = 0; p < players.size(); p++) {
            ServerPlayer player = players.get(p);
            AABB area = player.getBoundingBox().inflate(radius, 14.0, radius);
            List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, area);
            for (int i = 0; i < items.size(); i++) {
                ItemEntity item = items.get(i);
                if (item.isInWater()) {
                    continue;
                }
                Vector3d wind = WindManager.getWindVector(level, item.getX(), item.getY(), item.getZ());
                if (wind.lengthSquared() < 1.2) {
                    continue;
                }
                Vec3 vel = item.getDeltaMovement();
                double factor = item.onGround() ? 0.0045 : 0.011;
                item.setDeltaMovement(
                        vel.x + wind.x * factor,
                        vel.y + Math.max(0.0, wind.y * factor * 0.3),
                        vel.z + wind.z * factor
                );
            }
        }
    }

    private static long packCell(int x, int y, int z) {
        return (((long) x & 0x1FFFFFL) << 42) | (((long) y & 0xFFFFFL) << 22) | ((long) z & 0x3FFFFFL);
    }

    private static long packPair(int idA, int idB) {
        int lo = Math.min(idA, idB);
        int hi = Math.max(idA, idB);
        return (((long) lo) << 32) | (hi & 0xFFFFFFFFL);
    }
        }
