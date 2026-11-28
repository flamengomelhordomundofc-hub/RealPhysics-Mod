package com.realphysics.network;

import com.realphysics.RealPhysicsMod;
import com.realphysics.client.ClientPhysicsManager;
import com.realphysics.config.PhysicsConfig;
import com.realphysics.physics.PhysicsWorld;
import com.realphysics.physics.RigidBody;
import com.realphysics.wind.WindManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class PhysicsNetwork {

    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(RealPhysicsMod.MOD_ID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    private static int nextPacketId = 0;

    public static void register() {
        CHANNEL.messageBuilder(SpawnBodyPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SpawnBodyPacket::encode)
                .decoder(SpawnBodyPacket::decode)
                .consumerMainThread(SpawnBodyPacket::handle)
                .add();

        CHANNEL.messageBuilder(UpdateBodiesPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(UpdateBodiesPacket::encode)
                .decoder(UpdateBodiesPacket::decode)
                .consumerMainThread(UpdateBodiesPacket::handle)
                .add();

        CHANNEL.messageBuilder(RemoveBodiesPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(RemoveBodiesPacket::encode)
                .decoder(RemoveBodiesPacket::decode)
                .consumerMainThread(RemoveBodiesPacket::handle)
                .add();

        CHANNEL.messageBuilder(BlockImpactPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(BlockImpactPacket::encode)
                .decoder(BlockImpactPacket::decode)
                .consumerMainThread(BlockImpactPacket::handle)
                .add();

        CHANNEL.messageBuilder(PlacementAnimPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(PlacementAnimPacket::encode)
                .decoder(PlacementAnimPacket::decode)
                .consumerMainThread(PlacementAnimPacket::handle)
                .add();

        CHANNEL.messageBuilder(WindSyncPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(WindSyncPacket::encode)
                .decoder(WindSyncPacket::decode)
                .consumerMainThread(WindSyncPacket::handle)
                .add();

        CHANNEL.messageBuilder(ClearAllPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ClearAllPacket::encode)
                .decoder(ClearAllPacket::decode)
                .consumerMainThread(ClearAllPacket::handle)
                .add();

        CHANNEL.messageBuilder(RequestClearPacket.class, nextPacketId++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RequestClearPacket::encode)
                .decoder(RequestClearPacket::decode)
                .consumerMainThread(RequestClearPacket::handle)
                .add();
    }

    // ============== METODOS AUXILIARES DE ENVIO ==============

    public static void sendSpawnBody(ServerLevel level, RigidBody body) {
        SpawnBodyPacket pkt = new SpawnBodyPacket(
                body.id,
                Block.getId(body.blockState),
                body.position.x, body.position.y, body.position.z,
                body.orientation.x, body.orientation.y, body.orientation.z, body.orientation.w,
                (float) body.scale,
                (float) body.maxLifetimeSeconds
        );
        CHANNEL.send(PacketDistributor.DIMENSION.with(level::dimension), pkt);
    }

    public static void sendSyncBodySnapshotToPlayer(ServerPlayer player, List<RigidBody> bodies) {
        for (int i = 0; i < bodies.size(); i++) {
            RigidBody body = bodies.get(i);
            SpawnBodyPacket pkt = new SpawnBodyPacket(
                    body.id,
                    Block.getId(body.blockState),
                    body.position.x, body.position.y, body.position.z,
                    body.orientation.x, body.orientation.y, body.orientation.z, body.orientation.w,
                    (float) body.scale,
                    (float) Math.max(2.0, body.maxLifetimeSeconds - body.ageSeconds)
            );
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        }
    }

    public static void sendUpdateBodies(ServerLevel level, List<RigidBody> bodies) {
        // Divide em lotes de ate 64 corpos para manter pacotes compactos e rapidos
        int total = bodies.size();
        for (int start = 0; start < total; start += 64) {
            int end = Math.min(total, start + 64);
            List<BodyStateEntry> entries = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                RigidBody b = bodies.get(i);
                entries.add(new BodyStateEntry(
                        b.id,
                        b.position.x, b.position.y, b.position.z,
                        (float) b.orientation.x, (float) b.orientation.y, (float) b.orientation.z, (float) b.orientation.w,
                        (float) b.ageSeconds,
                        b.sleeping
                ));
            }
            CHANNEL.send(PacketDistributor.DIMENSION.with(level::dimension), new UpdateBodiesPacket(entries));
        }
    }

    public static void sendRemoveBodies(ServerLevel level, int[] ids) {
        if (ids == null || ids.length == 0) {
            return;
        }
        CHANNEL.send(PacketDistributor.DIMENSION.with(level::dimension), new RemoveBodiesPacket(ids));
    }

    public static void sendBlockImpact(
            ServerLevel level,
            BlockState state,
            double x, double y, double z,
            double impactSpeed,
            boolean shattered
    ) {
        double radius = PhysicsConfig.simulationDistance + 24.0;
        BlockImpactPacket pkt = new BlockImpactPacket(Block.getId(state), x, y, z, (float) impactSpeed, shattered);
        CHANNEL.send(
                PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(x, y, z, radius, level.dimension())),
                pkt
        );
    }

    public static void sendPlacementAnim(ServerLevel level, BlockPos pos, BlockState state, int faceOrdinal) {
        double radius = PhysicsConfig.simulationDistance + 20.0;
        PlacementAnimPacket pkt = new PlacementAnimPacket(pos, Block.getId(state), faceOrdinal);
        CHANNEL.send(
                PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                        pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, radius, level.dimension())),
                pkt
        );
    }

    public static void sendWindSync(ServerLevel level, float dirX, float dirZ, float strength, float gust) {
        CHANNEL.send(PacketDistributor.DIMENSION.with(level::dimension), new WindSyncPacket(dirX, dirZ, strength, gust));
    }

    public static void sendClearAll(ServerLevel level) {
        CHANNEL.send(PacketDistributor.DIMENSION.with(level::dimension), new ClearAllPacket());
    }

    public static void sendClearRequestToServer() {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new RequestClearPacket());
    }

    // ============== ESTRUTURAS DE PACOTES ==============

    public static final class BodyStateEntry {
        public final int id;
        public final double x, y, z;
        public final float qx, qy, qz, qw;
        public final float ageSeconds;
        public final boolean sleeping;

        public BodyStateEntry(int id, double x, double y, double z, float qx, float qy, float qz, float qw, float ageSeconds, boolean sleeping) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.qx = qx;
            this.qy = qy;
            this.qz = qz;
            this.qw = qw;
            this.ageSeconds = ageSeconds;
            this.sleeping = sleeping;
        }
    }

    public static final class SpawnBodyPacket {
        final int id;
        final int blockStateId;
        final double x, y, z;
        final double qx, qy, qz, qw;
        final float scale;
        final float maxLifetime;

        public SpawnBodyPacket(int id, int blockStateId, double x, double y, double z,
                               double qx, double qy, double qz, double qw, float scale, float maxLifetime) {
            this.id = id;
            this.blockStateId = blockStateId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.qx = qx;
            this.qy = qy;
            this.qz = qz;
            this.qw = qw;
            this.scale = scale;
            this.maxLifetime = maxLifetime;
        }

        public static void encode(SpawnBodyPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.id);
            buf.writeInt(msg.blockStateId);
            buf.writeDouble(msg.x);
            buf.writeDouble(msg.y);
            buf.writeDouble(msg.z);
            buf.writeFloat((float) msg.qx);
            buf.writeFloat((float) msg.qy);
            buf.writeFloat((float) msg.qz);
            buf.writeFloat((float) msg.qw);
            buf.writeFloat(msg.scale);
            buf.writeFloat(msg.maxLifetime);
        }

        public static SpawnBodyPacket decode(FriendlyByteBuf buf) {
            return new SpawnBodyPacket(
                    buf.readInt(),
                    buf.readInt(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(),
                    buf.readFloat()
            );
        }

        public static void handle(SpawnBodyPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    ClientPhysicsManager.handleSpawnBody(
                            msg.id, msg.blockStateId,
                            msg.x, msg.y, msg.z,
                            msg.qx, msg.qy, msg.qz, msg.qw,
                            msg.scale, msg.maxLifetime
                    )
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class UpdateBodiesPacket {
        final List<BodyStateEntry> entries;

        public UpdateBodiesPacket(List<BodyStateEntry> entries) {
            this.entries = entries;
        }

        public static void encode(UpdateBodiesPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.entries.size());
            for (int i = 0; i < msg.entries.size(); i++) {
                BodyStateEntry e = msg.entries.get(i);
                buf.writeInt(e.id);
                buf.writeDouble(e.x);
                buf.writeDouble(e.y);
                buf.writeDouble(e.z);
                buf.writeFloat(e.qx);
                buf.writeFloat(e.qy);
                buf.writeFloat(e.qz);
                buf.writeFloat(e.qw);
                buf.writeFloat(e.ageSeconds);
                buf.writeBoolean(e.sleeping);
            }
        }

        public static UpdateBodiesPacket decode(FriendlyByteBuf buf) {
            int count = buf.readInt();
            List<BodyStateEntry> list = new ArrayList<>(Math.min(count, 256));
            for (int i = 0; i < count; i++) {
                list.add(new BodyStateEntry(
                        buf.readInt(),
                        buf.readDouble(), buf.readDouble(), buf.readDouble(),
                        buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                        buf.readFloat(),
                        buf.readBoolean()
                ));
            }
            return new UpdateBodiesPacket(list);
        }

        public static void handle(UpdateBodiesPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    ClientPhysicsManager.handleUpdateBodies(msg.entries)
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class RemoveBodiesPacket {
        final int[] ids;

        public RemoveBodiesPacket(int[] ids) {
            this.ids = ids;
        }

        public static void encode(RemoveBodiesPacket msg, FriendlyByteBuf buf) {
            buf.writeVarIntArray(msg.ids);
        }

        public static RemoveBodiesPacket decode(FriendlyByteBuf buf) {
            return new RemoveBodiesPacket(buf.readVarIntArray());
        }

        public static void handle(RemoveBodiesPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    ClientPhysicsManager.handleRemoveBodies(msg.ids)
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class BlockImpactPacket {
        final int blockStateId;
        final double x, y, z;
        final float impactSpeed;
        final boolean shattered;

        public BlockImpactPacket(int blockStateId, double x, double y, double z, float impactSpeed, boolean shattered) {
            this.blockStateId = blockStateId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.impactSpeed = impactSpeed;
            this.shattered = shattered;
        }

        public static void encode(BlockImpactPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.blockStateId);
            buf.writeDouble(msg.x);
            buf.writeDouble(msg.y);
            buf.writeDouble(msg.z);
            buf.writeFloat(msg.impactSpeed);
            buf.writeBoolean(msg.shattered);
        }

        public static BlockImpactPacket decode(FriendlyByteBuf buf) {
            return new BlockImpactPacket(
                    buf.readInt(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(),
                    buf.readBoolean()
            );
        }

        public static void handle(BlockImpactPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    ClientPhysicsManager.handleBlockImpact(
                            msg.blockStateId, msg.x, msg.y, msg.z, msg.impactSpeed, msg.shattered
                    )
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class PlacementAnimPacket {
        final BlockPos pos;
        final int blockStateId;
        final int faceOrdinal;

        public PlacementAnimPacket(BlockPos pos, int blockStateId, int faceOrdinal) {
            this.pos = pos;
            this.blockStateId = blockStateId;
            this.faceOrdinal = faceOrdinal;
        }

        public static void encode(PlacementAnimPacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos);
            buf.writeInt(msg.blockStateId);
            buf.writeInt(msg.faceOrdinal);
        }

        public static PlacementAnimPacket decode(FriendlyByteBuf buf) {
            return new PlacementAnimPacket(buf.readBlockPos(), buf.readInt(), buf.readInt());
        }

        public static void handle(PlacementAnimPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    ClientPhysicsManager.handlePlacementAnim(msg.pos, msg.blockStateId, msg.faceOrdinal)
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class WindSyncPacket {
        final float dirX, dirZ, strength, gust;

        public WindSyncPacket(float dirX, float dirZ, float strength, float gust) {
            this.dirX = dirX;
            this.dirZ = dirZ;
            this.strength = strength;
            this.gust = gust;
        }

        public static void encode(WindSyncPacket msg, FriendlyByteBuf buf) {
            buf.writeFloat(msg.dirX);
            buf.writeFloat(msg.dirZ);
            buf.writeFloat(msg.strength);
            buf.writeFloat(msg.gust);
        }

        public static WindSyncPacket decode(FriendlyByteBuf buf) {
            return new WindSyncPacket(buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat());
        }

        public static void handle(WindSyncPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    WindManager.setClientWind(msg.dirX, msg.dirZ, msg.strength, msg.gust)
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class ClearAllPacket {
        public static void encode(ClearAllPacket msg, FriendlyByteBuf buf) {
        }

        public static ClearAllPacket decode(FriendlyByteBuf buf) {
            return new ClearAllPacket();
        }

        public static void handle(ClearAllPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                    ClientPhysicsManager.handleClearAll()
            ));
            ctx.get().setPacketHandled(true);
        }
    }

    public static final class RequestClearPacket {
        public static void encode(RequestClearPacket msg, FriendlyByteBuf buf) {
        }

        public static RequestClearPacket decode(FriendlyByteBuf buf) {
            return new RequestClearPacket();
        }

        public static void handle(RequestClearPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer sender = ctx.get().getSender();
                if (sender != null && sender.level() instanceof ServerLevel serverLevel) {
                    PhysicsWorld.get(serverLevel).clear(serverLevel);
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }
                         }
