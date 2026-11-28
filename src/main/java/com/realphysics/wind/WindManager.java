package com.realphysics.wind;

import com.realphysics.config.PhysicsConfig;
import com.realphysics.network.PhysicsNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.Map;

/**
 * Sistema de vento dinamico 3D.
 * Controla direcao, intensidade, rajadas em tempestades, turbulencia espacial
 * e protecao contra vento em ambientes fechados ou subterraneos.
 */
public class WindManager {

    private static final class WindState {
        double angle = 0.65;
        double targetAngle = 0.65;
        double strength = 0.75;
        double targetStrength = 0.75;
        double gust = 0.0;
        double gustTarget = 0.0;
        double timeSec = 0.0;
        int changeDirTicks = 300;
        int gustCooldownTicks = 120;
        int syncCounter = 0;
    }

    private static final Map<ResourceKey<Level>, WindState> SERVER_STATES = new HashMap<>();

    // Estado interpolado no cliente para renderizacao ultra fluida
    private static float clientTargetDirX = 0.8f;
    private static float clientTargetDirZ = 0.6f;
    private static float clientTargetStrength = 0.75f;
    private static float clientTargetGust = 0.0f;

    private static float clientDirX = 0.8f;
    private static float clientDirZ = 0.6f;
    private static float clientStrength = 0.75f;
    private static float clientGust = 0.0f;
    private static double clientTimeSec = 0.0;

    public static void unload(ServerLevel level) {
        SERVER_STATES.remove(level.dimension());
    }

    public static void clearAll() {
        SERVER_STATES.clear();
    }

    public static void tickServer(ServerLevel level) {
        WindState ws = SERVER_STATES.computeIfAbsent(level.dimension(), k -> new WindState());
        ws.timeSec += 0.05;

        if (!PhysicsConfig.physicsEnabled || PhysicsConfig.windIntensity <= 0.001) {
            ws.strength *= 0.9;
            ws.gust *= 0.85;
            ws.syncCounter++;
            if (ws.syncCounter >= 10) {
                ws.syncCounter = 0;
                PhysicsNetwork.sendWindSync(level, (float) Math.cos(ws.angle), (float) Math.sin(ws.angle), 0.0f, 0.0f);
            }
            return;
        }

        // Muda lentamente a direcao do vento de forma organica
        ws.changeDirTicks--;
        if (ws.changeDirTicks <= 0) {
            ws.targetAngle += (level.random.nextDouble() - 0.5) * 1.4;
            ws.changeDirTicks = 320 + level.random.nextInt(460);
        }
        ws.angle += (ws.targetAngle - ws.angle) * 0.008;

        // Define forca base conforme clima e dimensao
        boolean thundering = level.isThundering();
        boolean raining = level.isRaining();

        if (level.dimension() == Level.NETHER) {
            ws.targetStrength = 0.45 + 0.25 * Math.sin(ws.timeSec * 0.12);
        } else if (level.dimension() == Level.END) {
            ws.targetStrength = 1.15 + 0.40 * Math.sin(ws.timeSec * 0.18);
        } else if (thundering) {
            ws.targetStrength = 3.25 + 0.95 * Math.sin(ws.timeSec * 0.35);
        } else if (raining) {
            ws.targetStrength = 1.85 + 0.55 * Math.sin(ws.timeSec * 0.22);
        } else {
            ws.targetStrength = 0.65 + 0.45 * Math.sin(ws.timeSec * 0.11);
        }

        ws.strength += (ws.targetStrength - ws.strength) * 0.025;

        // Sistema de rajadas (mais frequentes e intensas em chuva e tempestade)
        ws.gustCooldownTicks--;
        if (ws.gustCooldownTicks <= 0) {
            if (thundering) {
                ws.gustTarget = 1.8 + level.random.nextDouble() * 2.4;
                ws.gustCooldownTicks = 35 + level.random.nextInt(65);
            } else if (raining) {
                ws.gustTarget = 0.8 + level.random.nextDouble() * 1.3;
                ws.gustCooldownTicks = 70 + level.random.nextInt(110);
            } else {
                ws.gustTarget = 0.25 + level.random.nextDouble() * 0.65;
                ws.gustCooldownTicks = 140 + level.random.nextInt(220);
            }
        } else {
            ws.gustTarget *= 0.965;
        }
        ws.gust += (ws.gustTarget - ws.gust) * 0.12;

        // Sincroniza para os clientes a cada 5 ticks (4 vezes por segundo)
        ws.syncCounter++;
        if (ws.syncCounter >= 5) {
            ws.syncCounter = 0;
            float dx = (float) Math.cos(ws.angle);
            float dz = (float) Math.sin(ws.angle);
            PhysicsNetwork.sendWindSync(level, dx, dz, (float) ws.strength, (float) ws.gust);
        }
    }

    public static void setClientWind(float dirX, float dirZ, float strength, float gust) {
        clientTargetDirX = dirX;
        clientTargetDirZ = dirZ;
        clientTargetStrength = strength;
        clientTargetGust = gust;
    }

    public static void tickClient() {
        clientTimeSec += 0.05;
        clientDirX += (clientTargetDirX - clientDirX) * 0.15f;
        clientDirZ += (clientTargetDirZ - clientDirZ) * 0.15f;
        float len = (float) Math.sqrt(clientDirX * clientDirX + clientDirZ * clientDirZ);
        if (len > 1e-4f) {
            clientDirX /= len;
            clientDirZ /= len;
        }
        clientStrength += (clientTargetStrength - clientStrength) * 0.15f;
        clientGust += (clientTargetGust - clientGust) * 0.20f;
    }

    public static float getClientDirX() {
        return clientDirX;
    }

    public static float getClientDirZ() {
        return clientDirZ;
    }

    public static float getClientStrength() {
        return clientStrength * (float) PhysicsConfig.windIntensity;
    }

    public static float getClientGust() {
        return clientGust * (float) PhysicsConfig.windIntensity;
    }

    public static double getClientTimeSeconds() {
        return clientTimeSec;
    }

    /**
     * Retorna o vetor de velocidade do vento 3D (m/s) em uma coordenada especifica do mundo.
     * Considera clima, turbulencia local, altitude e se o ponto esta a ceu aberto ou protegido.
     */
    public static Vector3d getWindVector(Level level, double x, double y, double z) {
        if (level == null || !PhysicsConfig.physicsEnabled || PhysicsConfig.windIntensity <= 0.001) {
            return new Vector3d();
        }

        double dirX;
        double dirZ;
        double baseStr;
        double gustStr;
        double time;

        if (!level.isClientSide && level instanceof ServerLevel serverLevel) {
            WindState ws = SERVER_STATES.get(serverLevel.dimension());
            if (ws == null) {
                return new Vector3d();
            }
            dirX = Math.cos(ws.angle);
            dirZ = Math.sin(ws.angle);
            baseStr = ws.strength;
            gustStr = ws.gust;
            time = ws.timeSec;
        } else {
            dirX = clientDirX;
            dirZ = clientDirZ;
            baseStr = clientStrength;
            gustStr = clientGust;
            time = clientTimeSec;
        }

        // Protecao contra vento em cavernas e interiores fechados
        BlockPos pos = BlockPos.containing(x, y + 0.5, z);
        double exposure = 1.0;
        if (level.isLoaded(pos)) {
            if (!level.canSeeSky(pos)) {
                // Verifica se pelo menos 1 bloco acima ou ao lado enxerga o ceu (ex: sob arvores ou janelas)
                if (level.canSeeSky(pos.above(2))) {
                    exposure = 0.55;
                } else if (y < 52.0 && level.dimension() == Level.OVERWORLD) {
                    return new Vector3d();
                } else {
                    exposure = 0.10;
                }
            }
        }

        // Vento ligeiramente mais forte em montanhas e altitudes elevadas
        double altitudeFactor = 1.0;
        if (y > 80.0) {
            altitudeFactor = Math.min(1.55, 1.0 + (y - 80.0) * 0.005);
        }

        // Ondas viajantes de turbulencia espacial para vento natural e organico
        double wavePhase = (x * dirX + z * dirZ) * 0.14 - time * 2.1;
        double spatialWave = 0.78 + 0.22 * Math.sin(wavePhase) + 0.14 * Math.cos(wavePhase * 0.53 + y * 0.12);

        double totalMag = (baseStr + gustStr) * PhysicsConfig.windIntensity * exposure * altitudeFactor * spatialWave;

        // Pequena componente perpendicular e vertical de redemoinho durante rajadas
        double swirl = Math.sin(x * 0.18 + z * 0.16 + time * 1.7) * 0.18 * totalMag;
        double updraft = Math.cos(x * 0.12 - z * 0.15 + time * 1.4) * 0.10 * totalMag;

        return new Vector3d(
                dirX * totalMag - dirZ * swirl,
                updraft,
                dirZ * totalMag + dirX * swirl
        );
    }
            }
