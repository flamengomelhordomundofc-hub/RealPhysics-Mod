package com.realphysics.config;

import net.minecraftforge.common.ForgeConfigSpec;

public class PhysicsConfig {

    public enum PhysicsQuality {
        LOW(1, 3, 0.45f, 16),
        MEDIUM(2, 5, 0.75f, 24),
        HIGH(3, 8, 1.0f, 36),
        ULTRA(4, 12, 1.35f, 48);

        public final int substeps;
        public final int solverIterations;
        public final float particleScale;
        public final int foliageScanRadius;

        PhysicsQuality(int substeps, int solverIterations, float particleScale, int foliageScanRadius) {
            this.substeps = substeps;
            this.solverIterations = solverIterations;
            this.particleScale = particleScale;
            this.foliageScanRadius = foliageScanRadius;
        }

        public PhysicsQuality next() {
            PhysicsQuality[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public String translationKey() {
            return "realphysics.config.quality." + this.name().toLowerCase();
        }
    }

    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.BooleanValue PHYSICS_ENABLED;
    public static final ForgeConfigSpec.DoubleValue GRAVITY_SCALE;
    public static final ForgeConfigSpec.DoubleValue WIND_INTENSITY;
    public static final ForgeConfigSpec.DoubleValue PARTICLE_AMOUNT;
    public static final ForgeConfigSpec.IntValue SIMULATION_DISTANCE;
    public static final ForgeConfigSpec.EnumValue<PhysicsQuality> PHYSICS_QUALITY;
    public static final ForgeConfigSpec.IntValue MAX_PHYSICS_BODIES;
    public static final ForgeConfigSpec.BooleanValue STRUCTURAL_COLLAPSE;
    public static final ForgeConfigSpec.BooleanValue PLACEMENT_ANIMATION;
    public static final ForgeConfigSpec.BooleanValue WATER_INTERACTION;
    public static final ForgeConfigSpec.BooleanValue FOLIAGE_WIND;
    public static final ForgeConfigSpec.BooleanValue SLEEP_OPTIMIZATION;
    public static final ForgeConfigSpec.IntValue MAX_PARTICLES;
    public static final ForgeConfigSpec.IntValue BODY_LIFETIME_SECONDS;

    // Cache rapido em memoria para evitar leitura de config dentro de loops de fisica
    public static volatile boolean physicsEnabled = true;
    public static volatile double gravityScale = 1.0;
    public static volatile double windIntensity = 1.0;
    public static volatile double particleAmount = 1.0;
    public static volatile int simulationDistance = 48;
    public static volatile PhysicsQuality physicsQuality = PhysicsQuality.HIGH;
    public static volatile int maxPhysicsBodies = 160;
    public static volatile boolean structuralCollapse = true;
    public static volatile boolean placementAnimation = true;
    public static volatile boolean waterInteraction = true;
    public static volatile boolean foliageWind = true;
    public static volatile boolean sleepOptimization = true;
    public static volatile int maxParticles = 600;
    public static volatile int bodyLifetimeSeconds = 45;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("Configuracoes gerais do RealPhysics").push("general");

        PHYSICS_ENABLED = builder
                .comment("Ativa ou desativa todo o sistema de fisica realista.")
                .define("physicsEnabled", true);

        GRAVITY_SCALE = builder
                .comment("Multiplicador da gravidade (1.0 = gravidade realista padrao ~18.5 m/s^2 no estilo Minecraft).")
                .defineInRange("gravityScale", 1.0, 0.1, 3.0);

        WIND_INTENSITY = builder
                .comment("Multiplicador da forca do vento dinamico.")
                .defineInRange("windIntensity", 1.0, 0.0, 3.0);

        PARTICLE_AMOUNT = builder
                .comment("Multiplicador da quantidade de fragmentos 3D e particulas de poeira.")
                .defineInRange("particleAmount", 1.0, 0.0, 2.5);

        SIMULATION_DISTANCE = builder
                .comment("Distancia maxima em blocos ao redor do jogador para simular fisica.")
                .defineInRange("simulationDistance", 48, 16, 128);

        PHYSICS_QUALITY = builder
                .comment("Nivel de precisao e qualidade da fisica (LOW, MEDIUM, HIGH, ULTRA).")
                .defineEnum("physicsQuality", PhysicsQuality.HIGH);

        MAX_PHYSICS_BODIES = builder
                .comment("Quantidade maxima simultanea de blocos fisicos simulados.")
                .defineInRange("maxPhysicsBodies", 160, 20, 500);

        STRUCTURAL_COLLAPSE = builder
                .comment("Permite que estruturas sem sustentacao desmoronem fisicamente.")
                .define("structuralCollapse", true);

        PLACEMENT_ANIMATION = builder
                .comment("Ativa animacao fisica suave ao colocar blocos.")
                .define("placementAnimation", true);

        WATER_INTERACTION = builder
                .comment("Ativa flutuabilidade, arrasto e correnteza na agua para objetos fisicos.")
                .define("waterInteraction", true);

        FOLIAGE_WIND = builder
                .comment("Ativa reacao visual de folhas, grama e vegetacao ao vento.")
                .define("foliageWind", true);

        SLEEP_OPTIMIZATION = builder
                .comment("Coloca objetos parados em modo de sono para economizar CPU/FPS.")
                .define("sleepOptimization", true);

        MAX_PARTICLES = builder
                .comment("Limite maximo simultaneo de particulas e fragmentos fisicos no cliente.")
                .defineInRange("maxParticles", 600, 60, 2000);

        BODY_LIFETIME_SECONDS = builder
                .comment("Tempo em segundos antes que blocos soltos decaiam suavemente.")
                .defineInRange("bodyLifetimeSeconds", 45, 10, 300);

        builder.pop();
        SPEC = builder.build();
    }

    public static void bake() {
        if (!SPEC.isLoaded()) {
            return;
        }
        physicsEnabled = PHYSICS_ENABLED.get();
        gravityScale = GRAVITY_SCALE.get();
        windIntensity = WIND_INTENSITY.get();
        particleAmount = PARTICLE_AMOUNT.get();
        simulationDistance = SIMULATION_DISTANCE.get();
        physicsQuality = PHYSICS_QUALITY.get();
        maxPhysicsBodies = MAX_PHYSICS_BODIES.get();
        structuralCollapse = STRUCTURAL_COLLAPSE.get();
        placementAnimation = PLACEMENT_ANIMATION.get();
        waterInteraction = WATER_INTERACTION.get();
        foliageWind = FOLIAGE_WIND.get();
        sleepOptimization = SLEEP_OPTIMIZATION.get();
        maxParticles = MAX_PARTICLES.get();
        bodyLifetimeSeconds = BODY_LIFETIME_SECONDS.get();
    }

    public static void saveToDisk() {
        if (!SPEC.isLoaded()) {
            return;
        }
        PHYSICS_ENABLED.set(physicsEnabled);
        GRAVITY_SCALE.set(clampDouble(gravityScale, 0.1, 3.0));
        WIND_INTENSITY.set(clampDouble(windIntensity, 0.0, 3.0));
        PARTICLE_AMOUNT.set(clampDouble(particleAmount, 0.0, 2.5));
        SIMULATION_DISTANCE.set(clampInt(simulationDistance, 16, 128));
        PHYSICS_QUALITY.set(physicsQuality);
        MAX_PHYSICS_BODIES.set(clampInt(maxPhysicsBodies, 20, 500));
        STRUCTURAL_COLLAPSE.set(structuralCollapse);
        PLACEMENT_ANIMATION.set(placementAnimation);
        WATER_INTERACTION.set(waterInteraction);
        FOLIAGE_WIND.set(foliageWind);
        SLEEP_OPTIMIZATION.set(sleepOptimization);
        MAX_PARTICLES.set(clampInt(maxParticles, 60, 2000));
        BODY_LIFETIME_SECONDS.set(clampInt(bodyLifetimeSeconds, 10, 300));
        SPEC.save();
    }

    public static void applyLowEndPreset() {
        physicsEnabled = true;
        physicsQuality = PhysicsQuality.LOW;
        maxPhysicsBodies = 45;
        simulationDistance = 24;
        particleAmount = 0.45;
        maxParticles = 180;
        sleepOptimization = true;
        structuralCollapse = true;
        waterInteraction = true;
        foliageWind = true;
        placementAnimation = true;
        bodyLifetimeSeconds = 25;
        saveToDisk();
    }

    public static void resetDefaults() {
        physicsEnabled = true;
        gravityScale = 1.0;
        windIntensity = 1.0;
        particleAmount = 1.0;
        simulationDistance = 48;
        physicsQuality = PhysicsQuality.HIGH;
        maxPhysicsBodies = 160;
        structuralCollapse = true;
        placementAnimation = true;
        waterInteraction = true;
        foliageWind = true;
        sleepOptimization = true;
        maxParticles = 600;
        bodyLifetimeSeconds = 45;
        saveToDisk();
    }

    public static int getEffectiveMaxParticles() {
        int scaled = (int) Math.round(maxParticles * physicsQuality.particleScale * Math.max(0.2, particleAmount));
        return Math.max(40, Math.min(2400, scaled));
    }

    public static double getGravityAcceleration() {
        // Gravidade calibrada para blocos de 1 metro no ritmo do Minecraft
        return 19.6 * gravityScale;
    }

    private static double clampDouble(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
