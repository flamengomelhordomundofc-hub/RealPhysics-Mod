package com.realphysics.physics;

import com.realphysics.config.PhysicsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sistema de estabilidade estrutural e desmoronamento fisico realista.
 * Detecta construcoes, pontes, arvores, tetos sem sustentacao e avalanches de areia/cascalho,
 * preservando terreno geologico continuo e blocos com inventario.
 */
public class StructuralIntegrity {

    private static final int MAX_ISLAND_SCAN = 88;
    private static final int MAX_COLLAPSE_PER_TICK = 4;

    private static final class PendingCollapse {
        final BlockPos pos;
        final BlockPos originFailure;
        int delayTicks;

        PendingCollapse(BlockPos pos, BlockPos originFailure, int delayTicks) {
            this.pos = pos.immutable();
            this.originFailure = originFailure.immutable();
            this.delayTicks = delayTicks;
        }
    }

    private static final Map<ResourceKey<Level>, ArrayDeque<PendingCollapse>> QUEUES = new HashMap<>();
    private static final Map<ResourceKey<Level>, Set<BlockPos>> QUEUED_POSITIONS = new HashMap<>();

    public static void unload(ServerLevel level) {
        QUEUES.remove(level.dimension());
        QUEUED_POSITIONS.remove(level.dimension());
    }

    public static void clearAll() {
        QUEUES.clear();
        QUEUED_POSITIONS.clear();
    }

    /**
     * Chamado quando um bloco e quebrado ou destruido para avaliar estabilidade dos vizinhos.
     */
    public static void onBlockRemoved(ServerLevel level, BlockPos brokenPos) {
        if (!PhysicsConfig.physicsEnabled || !PhysicsConfig.structuralCollapse) {
            return;
        }

        // Acorda corpos dormindo proximos ao bloco quebrado
        PhysicsWorld.get(level).wakeBodiesNear(brokenPos, 3.0);

        List<BlockPos> candidates = new ArrayList<>(12);
        // Verifica bloco acima, laterais e diagonais superiores (importante para avalanches de areia/cascalho)
        candidates.add(brokenPos.above());
        candidates.add(brokenPos.north());
        candidates.add(brokenPos.south());
        candidates.add(brokenPos.east());
        candidates.add(brokenPos.west());
        candidates.add(brokenPos.above().north());
        candidates.add(brokenPos.above().south());
        candidates.add(brokenPos.above().east());
        candidates.add(brokenPos.above().west());

        Set<BlockPos> alreadyEvaluated = new HashSet<>();
        for (int i = 0; i < candidates.size(); i++) {
            BlockPos candidate = candidates.get(i);
            if (!level.isLoaded(candidate) || alreadyEvaluated.contains(candidate)) {
                continue;
            }
            evaluateBlockStability(level, candidate, brokenPos, alreadyEvaluated);
        }
    }

    private static void evaluateBlockStability(
            ServerLevel level,
            BlockPos startPos,
            BlockPos originFailure,
            Set<BlockPos> globalChecked
    ) {
        BlockState startState = level.getBlockState(startPos);
        if (!MaterialPhysics.isCollapsible(level, startPos, startState)) {
            return;
        }

        MaterialPhysics.Properties props = MaterialPhysics.getProperties(startState);

        // 1. Materiais granulares (Areia, Cascalho, Po de Concreto): colapso imediato e deslizamento em encostas
        if (props.granular) {
            if (isGranularUnstable(level, startPos)) {
                queueCollapse(level, startPos, originFailure, 1);
                // Propaga para coluna granular acima
                BlockPos above = startPos.above();
                for (int h = 0; h < 12; h++) {
                    BlockState s = level.getBlockState(above);
                    if (MaterialPhysics.isCollapsible(level, above, s) && MaterialPhysics.getProperties(s).granular) {
                        queueCollapse(level, above, originFailure, 2 + h);
                        above = above.above();
                    } else {
                        break;
                    }
                }
            }
            return;
        }

        // 2. Se o bloco tem apoio solido diretamente embaixo e nao esta isolado, esta estavel
        if (hasDirectVerticalSupport(level, startPos, 3)) {
            return;
        }

        // 3. Verifica se faz parte de uma ilha desconectada ou de um balanco maior que o limite do material
        int maxSpan = Math.max(1, props.structuralSpan);
        boolean supported = false;

        ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
        Map<BlockPos, Integer> horizontalDist = new HashMap<>();
        List<BlockPos> visitedIsland = new ArrayList<>();

        frontier.add(startPos);
        horizontalDist.put(startPos, 0);

        while (!frontier.isEmpty()) {
            BlockPos curr = frontier.poll();
            int hDist = horizontalDist.get(curr);
            visitedIsland.add(curr);
            globalChecked.add(curr);

            // Se a massa conectada for muito grande, pertence ao terreno/estrutura pesada ancorada
            if (visitedIsland.size() >= MAX_ISLAND_SCAN) {
                supported = true;
                break;
            }

            // Verifica se este ponto alcanca uma coluna vertical ancorada dentro do vao permitido
            if (hDist <= maxSpan && hasDirectVerticalSupport(level, curr, 3)) {
                supported = true;
                break;
            }

            for (Direction dir : Direction.values()) {
                BlockPos next = curr.relative(dir);
                if (horizontalDist.containsKey(next) || !level.isLoaded(next)) {
                    continue;
                }
                BlockState nextState = level.getBlockState(next);
                if (!nextState.blocksMotion() || nextState.isAir()) {
                    continue;
                }

                // Atingiu bloco indestrutivel/ancora (ex: obsidiana, bedrock, bloco com inventario)
                if (!MaterialPhysics.isCollapsible(level, next, nextState)) {
                    if (hDist <= maxSpan) {
                        supported = true;
                        break;
                    }
                    continue;
                }

                int nextHDist = (dir.getAxis().isHorizontal()) ? (hDist + 1) : hDist;
                MaterialPhysics.Properties nextProps = MaterialPhysics.getProperties(nextState);
                int allowedSpan = Math.max(maxSpan, nextProps.structuralSpan);

                if (nextHDist <= allowedSpan + 2) {
                    horizontalDist.put(next, nextHDist);
                    frontier.add(next);
                }
            }

            if (supported) {
                break;
            }
        }

        if (!supported && !visitedIsland.isEmpty()) {
            // Ordena de baixo para cima para o desmoronamento acontecer de forma natural e dramatica
            visitedIsland.sort(Comparator.comparingInt(BlockPos::getY));
            int cap = Math.min(visitedIsland.size(), 36);
            for (int i = 0; i < cap; i++) {
                BlockPos collapsePos = visitedIsland.get(i);
                int delay = 2 + (i / 2);
                queueCollapse(level, collapsePos, originFailure, delay);
            }
        }
    }

    private static boolean isGranularUnstable(ServerLevel level, BlockPos pos) {
        BlockPos below = pos.below();
        if (!level.isLoaded(below)) {
            return false;
        }
        BlockState belowState = level.getBlockState(below);
        if (belowState.isAir() || !belowState.blocksMotion()) {
            return true;
        }

        // Angulo de repouso: se houver espaco livre na lateral E abaixo da lateral, e outro bloco granular em cima, desliza!
        BlockState aboveState = level.getBlockState(pos.above());
        if (aboveState.blocksMotion()) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos side = pos.relative(dir);
                BlockPos sideBelow = side.below();
                if (!level.getBlockState(side).blocksMotion() && !level.getBlockState(sideBelow).blocksMotion()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Verifica se existe uma coluna solida vertical nao-granular abaixo de 'pos'.
     */
    private static boolean hasDirectVerticalSupport(ServerLevel level, BlockPos pos, int depthCheck) {
        for (int i = 1; i <= depthCheck; i++) {
            BlockPos check = pos.below(i);
            if (!level.isLoaded(check)) {
                return true;
            }
            BlockState s = level.getBlockState(check);
            if (s.isAir() || !s.blocksMotion()) {
                return false;
            }
            // Se atingir bloco indestrutivel/ancora logo abaixo, esta 100% sustentado
            if (!MaterialPhysics.isCollapsible(level, check, s)) {
                return true;
            }
            if (MaterialPhysics.getProperties(s).granular) {
                return false;
            }
        }
        return true;
    }

    private static void queueCollapse(ServerLevel level, BlockPos pos, BlockPos originFailure, int delayTicks) {
        ResourceKey<Level> dim = level.dimension();
        Set<BlockPos> posSet = QUEUED_POSITIONS.computeIfAbsent(dim, k -> new HashSet<>());
        BlockPos immutable = pos.immutable();
        if (!posSet.add(immutable)) {
            return;
        }
        ArrayDeque<PendingCollapse> queue = QUEUES.computeIfAbsent(dim, k -> new ArrayDeque<>());
        if (queue.size() < 240) {
            queue.addLast(new PendingCollapse(immutable, originFailure, Math.max(1, delayTicks)));
        } else {
            posSet.remove(immutable);
        }
    }

    public static void tick(ServerLevel level) {
        if (!PhysicsConfig.physicsEnabled || !PhysicsConfig.structuralCollapse) {
            return;
        }

        ResourceKey<Level> dim = level.dimension();
        ArrayDeque<PendingCollapse> queue = QUEUES.get(dim);
        if (queue == null || queue.isEmpty()) {
            return;
        }

        Set<BlockPos> posSet = QUEUED_POSITIONS.get(dim);
        PhysicsWorld world = PhysicsWorld.get(level);

        int processed = 0;
        int inspected = 0;
        int queueSize = queue.size();

        while (inspected < queueSize && processed < MAX_COLLAPSE_PER_TICK && !queue.isEmpty()) {
            inspected++;
            PendingCollapse item = queue.pollFirst();
            if (item == null) {
                break;
            }

            if (item.delayTicks > 0) {
                item.delayTicks--;
                queue.addLast(item);
                continue;
            }

            if (posSet != null) {
                posSet.remove(item.pos);
            }

            if (!level.isLoaded(item.pos)) {
                continue;
            }

            BlockState state = level.getBlockState(item.pos);
            if (!MaterialPhysics.isCollapsible(level, item.pos, state)) {
                continue;
            }

            // Revalida rapidamente se ganhou suporte novo antes de cair
            MaterialPhysics.Properties props = MaterialPhysics.getProperties(state);
            if (!props.granular && hasDirectVerticalSupport(level, item.pos, 2)) {
                continue;
            }

            detachBlockAsRigidBody(level, world, item.pos, item.originFailure, state);
            processed++;
        }
    }

    private static void detachBlockAsRigidBody(
            ServerLevel level,
            PhysicsWorld world,
            BlockPos pos,
            BlockPos originFailure,
            BlockState state
    ) {
        // Dropa recursos normalmente no sobrevivencia para o jogador nunca perder itens de arvores/estruturas
        Block.dropResources(state, level, pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);

        SoundType soundType = state.getSoundType();
        level.playSound(
                null,
                pos.getX() + 0.5,
                pos.getY() + 0.5,
                pos.getZ() + 0.5,
                soundType.getBreakSound(),
                SoundSource.BLOCKS,
                soundType.getVolume() * 0.55f,
                soundType.getPitch() * 0.85f
        );

        // Calcula inclinacao/velocidade inicial natural em direcao a falha de sustentacao
        double dx = (originFailure.getX() - pos.getX());
        double dz = (originFailure.getZ() - pos.getZ());
        double horizLen = Math.sqrt(dx * dx + dz * dz);
        double leanX = horizLen > 0.01 ? (dx / horizLen) * 0.85 : (level.random.nextDouble() - 0.5) * 0.7;
        double leanZ = horizLen > 0.01 ? (dz / horizLen) * 0.85 : (level.random.nextDouble() - 0.5) * 0.7;

        Vector3d spawnPos = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        Vector3d initVel = new Vector3d(
                leanX + (level.random.nextDouble() - 0.5) * 0.45,
                -0.35,
                leanZ + (level.random.nextDouble() - 0.5) * 0.45
        );
        // Torque de tombamento coerente com a direcao de queda
        Vector3d initSpin = new Vector3d(
                leanZ * 1.4 + (level.random.nextDouble() - 0.5) * 0.9,
                (level.random.nextDouble() - 0.5) * 0.8,
                -leanX * 1.4 + (level.random.nextDouble() - 0.5) * 0.9
        );

        world.spawnBlockBody(level, state, spawnPos, 0.98, initVel, initSpin);
    }
        }
