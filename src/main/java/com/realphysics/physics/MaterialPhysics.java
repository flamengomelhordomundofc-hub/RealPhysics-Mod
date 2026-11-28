package com.realphysics.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.Tags;

public class MaterialPhysics {

    public enum MaterialCategory {
        STONE,
        METAL,
        OBSIDIAN,
        WOOD,
        DIRT,
        SAND,
        GRAVEL,
        GLASS,
        ICE,
        SLIME,
        HONEY,
        WOOL,
        LEAVES,
        SNOW,
        TERRACOTTA,
        GENERIC
    }

    public static final class Properties {
        public final MaterialCategory category;
        public final double density;          // < 1.0 flutua na agua; > 1.0 afunda
        public final double restitution;      // Elasticidade / quique (0.0 a 0.92)
        public final double staticFriction;   // Atrito estatico
        public final double dynamicFriction;  // Atrito cinetico
        public final double airDrag;          // Arrasto aerodinamico
        public final double windSensitivity;  // Quanto o vento empurra este material
        public final int structuralSpan;      // Alcance horizontal maximo sem suporte direto
        public final boolean granular;        // Areia / cascalho: escorrega facilmente
        public final boolean shatters;        // Vidro / gelo: estilhaca em impactos fortes
        public final int baseDebrisCount;     // Fragmentos 3D padrao ao quebrar
        public final float dustFactor;        // Quantidade de poeira gerada

        public Properties(
                MaterialCategory category,
                double density,
                double restitution,
                double staticFriction,
                double dynamicFriction,
                double airDrag,
                double windSensitivity,
                int structuralSpan,
                boolean granular,
                boolean shatters,
                int baseDebrisCount,
                float dustFactor
        ) {
            this.category = category;
            this.density = density;
            this.restitution = restitution;
            this.staticFriction = staticFriction;
            this.dynamicFriction = dynamicFriction;
            this.airDrag = airDrag;
            this.windSensitivity = windSensitivity;
            this.structuralSpan = structuralSpan;
            this.granular = granular;
            this.shatters = shatters;
            this.baseDebrisCount = baseDebrisCount;
            this.dustFactor = dustFactor;
        }
    }

    private static final Properties PROPS_STONE = new Properties(
            MaterialCategory.STONE, 2.6, 0.20, 0.70, 0.56, 0.008, 0.12, 4, false, false, 9, 0.95f);
    private static final Properties PROPS_METAL = new Properties(
            MaterialCategory.METAL, 5.2, 0.26, 0.48, 0.36, 0.005, 0.05, 8, false, false, 7, 0.35f);
    private static final Properties PROPS_OBSIDIAN = new Properties(
            MaterialCategory.OBSIDIAN, 6.8, 0.18, 0.66, 0.52, 0.004, 0.03, 10, false, false, 8, 0.50f);
    private static final Properties PROPS_WOOD = new Properties(
            MaterialCategory.WOOD, 0.72, 0.34, 0.58, 0.44, 0.018, 0.62, 5, false, false, 10, 0.55f);
    private static final Properties PROPS_DIRT = new Properties(
            MaterialCategory.DIRT, 1.55, 0.07, 0.78, 0.65, 0.015, 0.38, 2, false, false, 10, 1.15f);
    private static final Properties PROPS_SAND = new Properties(
            MaterialCategory.SAND, 1.65, 0.03, 0.52, 0.38, 0.020, 0.95, 0, true, false, 12, 1.55f);
    private static final Properties PROPS_GRAVEL = new Properties(
            MaterialCategory.GRAVEL, 1.85, 0.11, 0.58, 0.45, 0.014, 0.45, 0, true, false, 12, 1.25f);
    private static final Properties PROPS_GLASS = new Properties(
            MaterialCategory.GLASS, 2.2, 0.18, 0.32, 0.24, 0.012, 0.30, 2, false, true, 16, 0.20f);
    private static final Properties PROPS_ICE = new Properties(
            MaterialCategory.ICE, 0.90, 0.28, 0.07, 0.04, 0.010, 0.35, 3, false, true, 13, 0.30f);
    private static final Properties PROPS_SLIME = new Properties(
            MaterialCategory.SLIME, 0.92, 0.88, 0.35, 0.25, 0.016, 0.48, 3, false, false, 8, 0.15f);
    private static final Properties PROPS_HONEY = new Properties(
            MaterialCategory.HONEY, 1.15, 0.02, 1.35, 1.10, 0.025, 0.25, 4, false, false, 7, 0.15f);
    private static final Properties PROPS_WOOL = new Properties(
            MaterialCategory.WOOL, 0.48, 0.26, 0.76, 0.62, 0.042, 1.55, 3, false, false, 8, 0.40f);
    private static final Properties PROPS_LEAVES = new Properties(
            MaterialCategory.LEAVES, 0.32, 0.14, 0.68, 0.55, 0.075, 2.65, 4, false, false, 11, 0.30f);
    private static final Properties PROPS_SNOW = new Properties(
            MaterialCategory.SNOW, 0.58, 0.04, 0.48, 0.36, 0.036, 1.75, 1, false, false, 11, 1.05f);
    private static final Properties PROPS_TERRACOTTA = new Properties(
            MaterialCategory.TERRACOTTA, 2.15, 0.16, 0.68, 0.54, 0.010, 0.18, 3, false, false, 9, 0.90f);
    private static final Properties PROPS_GENERIC = new Properties(
            MaterialCategory.GENERIC, 1.75, 0.18, 0.62, 0.50, 0.015, 0.32, 3, false, false, 8, 0.65f);

    public static Properties getProperties(BlockState state) {
        if (state == null || state.isAir()) {
            return PROPS_GENERIC;
        }

        Block block = state.getBlock();
        SoundType sound = state.getSoundType();

        // Materiais especiais primeiro
        if (block == Blocks.SLIME_BLOCK || sound == SoundType.SLIME_BLOCK) {
            return PROPS_SLIME;
        }
        if (block == Blocks.HONEY_BLOCK || sound == SoundType.HONEY_BLOCK) {
            return PROPS_HONEY;
        }
        if (block == Blocks.OBSIDIAN || block == Blocks.CRYING_OBSIDIAN || state.is(Tags.Blocks.OBSIDIAN)) {
            return PROPS_OBSIDIAN;
        }
        if (state.is(BlockTags.ICE)) {
            return PROPS_ICE;
        }
        if (state.is(Tags.Blocks.GLASS) || state.is(Tags.Blocks.GLASS_PANES)
                || block == Blocks.GLASS || block == Blocks.TINTED_GLASS || sound == SoundType.GLASS) {
            return PROPS_GLASS;
        }
        if (state.is(BlockTags.LEAVES)) {
            return PROPS_LEAVES;
        }
        if (state.is(BlockTags.WOOL) || sound == SoundType.WOOL || block == Blocks.HAY_BLOCK
                || block == Blocks.SPONGE || block == Blocks.WET_SPONGE) {
            return PROPS_WOOL;
        }
        if (state.is(BlockTags.SNOW) || sound == SoundType.SNOW) {
            return PROPS_SNOW;
        }
        if (sound == SoundType.METAL || sound == SoundType.ANVIL || sound == SoundType.COPPER
                || state.is(Tags.Blocks.STORAGE_BLOCKS)) {
            return PROPS_METAL;
        }
        if (state.is(Tags.Blocks.GRAVEL) || block == Blocks.GRAVEL) {
            return PROPS_GRAVEL;
        }
        if (state.is(BlockTags.SAND) || state.is(Tags.Blocks.SAND)
                || block == Blocks.SOUL_SAND || sound == SoundType.SAND
                || block instanceof FallingBlock) {
            return PROPS_SAND;
        }
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS)
                || state.is(BlockTags.WOODEN_SLABS) || state.is(BlockTags.WOODEN_STAIRS)
                || state.is(BlockTags.WOODEN_FENCES) || sound == SoundType.WOOD) {
            return PROPS_WOOD;
        }
        if (state.is(BlockTags.TERRACOTTA)) {
            return PROPS_TERRACOTTA;
        }
        if (state.is(BlockTags.DIRT) || block == Blocks.SOUL_SOIL
                || sound == SoundType.GRASS || sound == SoundType.MUD || sound == SoundType.MOSS) {
            return PROPS_DIRT;
        }
        if (state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.BASE_STONE_NETHER)
                || state.is(BlockTags.STONE_BRICKS) || state.is(Tags.Blocks.STONE)
                || state.is(Tags.Blocks.COBBLESTONE) || state.is(Tags.Blocks.ORES)
                || sound == SoundType.STONE || sound == SoundType.DEEPSLATE || sound == SoundType.AMETHYST) {
            return PROPS_STONE;
        }

        return PROPS_GENERIC;
    }

    /**
     * Verifica se o bloco pode ser convertido em corpo rigido 3D (quebra/desmoronamento).
     * Protege blocos indestrutiveis, liquidos e blocos com inventario/BlockEntity (baus, fornalhas, maquinas de outros mods).
     */
    public static boolean isSolidPhysicsEligible(Level level, BlockPos pos, BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        if (state.hasBlockEntity()) {
            return false;
        }
        float destroySpeed = state.getDestroySpeed(level, pos);
        if (destroySpeed < 0.0f) {
            // Bedrock, portal do End, bloco de comando, etc.
            return false;
        }
        return state.blocksMotion();
    }

    /**
     * Verifica se o bloco pode sofrer colapso estrutural.
     * Evita desmoronar terreno solido profundo e preserva blocos delicados ou com inventario.
     */
    public static boolean isCollapsible(Level level, BlockPos pos, BlockState state) {
        if (!isSolidPhysicsEligible(level, pos, state)) {
            return false;
        }
        Block block = state.getBlock();
        return block != Blocks.BEDROCK
                && block != Blocks.OBSIDIAN
                && block != Blocks.CRYING_OBSIDIAN;
    }

    /**
     * Verifica se o bloco e vegetacao que reage visualmente ao vento.
     */
    public static boolean isWindReactiveVegetation(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        Block block = state.getBlock();
        return state.is(BlockTags.LEAVES)
                || state.is(BlockTags.FLOWERS)
                || state.is(BlockTags.CROPS)
                || state.is(BlockTags.SAPLINGS)
                || block == Blocks.GRASS
                || block == Blocks.TALL_GRASS
                || block == Blocks.FERN
                || block == Blocks.LARGE_FERN
                || block == Blocks.VINE
                || block == Blocks.SUGAR_CANE
                || block == Blocks.DEAD_BUSH;
    }
      }
