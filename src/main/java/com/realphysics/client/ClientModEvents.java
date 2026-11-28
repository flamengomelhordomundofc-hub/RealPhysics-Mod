package com.realphysics.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.realphysics.RealPhysicsMod;
import com.realphysics.network.PhysicsNetwork;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

public class ClientModEvents {

    public static KeyMapping KEY_OPEN_CONFIG;
    public static KeyMapping KEY_CLEAR_BODIES;

    public static void registerConfigScreen() {
        ModLoadingContext.get().registerExtensionPoint(
                ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, prevScreen) -> new PhysicsConfigScreen(prevScreen))
        );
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
