package com.realphysics.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.realphysics.RealPhysicsMod;
import com.realphysics.config.PhysicsConfig;
import com.realphysics.network.PhysicsNetwork;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ClientModEvents {

    public static KeyMapping KEY_OPEN_CONFIG;
    public static KeyMapping KEY_CLEAR_BODIES;

    // Guarda o modelo 3D original de cada luminaria pendurada para o nosso renderizador balancar em 3D sem duplicar
    private static final Map<BlockState, BakedModel> ORIGINAL_LANTERN_MODELS = new HashMap<>();

    public static BakedModel getOriginalLanternModel(BlockState state) {
        return ORIGINAL_LANTERN_MODELS.get(state);
    }

    public static void registerConfigScreen() {
        ModLoadingContext.get().registerExtensionPoint(
                ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, prevScreen) -> new PhysicsConfigScreen(prevScreen))
        );
    }

    private static final class HangingLanternProxyModel extends BakedModelWrapper<BakedModel> {
        public HangingLanternProxyModel(BakedModel originalModel) {
            super(originalModel);
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand) {
            if (PhysicsConfig.physicsEnabled) {
                return Collections.emptyList();
            }
            return super.getQuads(state, side, rand);
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(
                @Nullable BlockState state,
                @Nullable Direction side,
                @NotNull RandomSource rand,
                @NotNull ModelData extraData,
                @Nullable RenderType renderType
        ) {
            // Quando renderType != null e a malha estatica do chunk -> oculta para nao duplicar com a luminaria balancando!
            if (PhysicsConfig.physicsEnabled && renderType != null) {
                return Collections.emptyList();
            }
            return super.getQuads(state, side, rand, extraData, renderType);
        }
    }

    @Mod.EventBusSubscriber(modid = RealPhysicsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static class ModBusClientEvents {

        @SubscribeEvent
        public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
            KEY_OPEN_CONFIG = new KeyMapping(
                    "key.realphysics.open_config",
                    InputConstants.Type.KEYSYM,
                    GLFW.GLFW_KEY_P,
                    "key.categories.realphysics"
            );
            KEY_CLEAR_BODIES = new KeyMapping(
                    "key.realphysics.clear_bodies",
                    InputConstants.Type.KEYSYM,
                    GLFW.GLFW_KEY_K,
                    "key.categories.realphysics"
            );
            event.register(KEY_OPEN_CONFIG);
            event.register(KEY_CLEAR_BODIES);
        }

        @SubscribeEvent
        public static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
            ORIGINAL_LANTERN_MODELS.clear();
            Map<ResourceLocation, BakedModel> models = event.getModels();
            wrapHangingLanternBlock(models, Blocks.LANTERN);
            wrapHangingLanternBlock(models, Blocks.SOUL_LANTERN);
        }

        private static void wrapHangingLanternBlock(Map<ResourceLocation, BakedModel> models, Block lanternBlock) {
            for (BlockState state : lanternBlock.getStateDefinition().getPossibleStates()) {
                if (state.hasProperty(LanternBlock.HANGING) && state.getValue(LanternBlock.HANGING)) {
                    ModelResourceLocation mrl = BlockModelShaper.stateToModelLocation(state);
                    BakedModel original = models.get(mrl);
                    if (original != null) {
                        ORIGINAL_LANTERN_MODELS.put(state, original);
                        models.put(mrl, new HangingLanternProxyModel(original));
                    }
                }
            }
        }
    }

    @Mod.EventBusSubscriber(modid = RealPhysicsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static class ForgeBusClientEvents {

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) {
                return;
            }

            ClientPhysicsManager.tickClient();

            Minecraft mc = Minecraft.getInstance();
            if (KEY_OPEN_CONFIG != null) {
                while (KEY_OPEN_CONFIG.consumeClick()) {
                    if (mc.screen == null) {
                        mc.setScreen(new PhysicsConfigScreen(null));
                    }
                }
            }
            if (KEY_CLEAR_BODIES != null) {
                while (KEY_CLEAR_BODIES.consumeClick()) {
                    ClientPhysicsManager.handleClearAll();
                    if (mc.getConnection() != null) {
                        PhysicsNetwork.sendClearRequestToServer();
                    }
                    if (mc.player != null) {
                        mc.player.displayClientMessage(Component.translatable("realphysics.msg.cleared"), true);
                    }
                }
            }
        }

        @SubscribeEvent
        public static void onRenderLevelStage(RenderLevelStageEvent event) {
            PhysicsRenderer.onRenderLevelStage(event);
        }

        @SubscribeEvent
        public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
            ClientPhysicsManager.handleClearAll();
        }
    }
}
