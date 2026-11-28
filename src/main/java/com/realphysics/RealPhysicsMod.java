package com.realphysics;

import com.realphysics.client.ClientModEvents;
import com.realphysics.config.PhysicsConfig;
import com.realphysics.event.PhysicsEventHandler;
import com.realphysics.network.PhysicsNetwork;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(RealPhysicsMod.MOD_ID)
public class RealPhysicsMod {

    public static final String MOD_ID = "realphysics";
    public static final Logger LOGGER = LoggerFactory.getLogger("RealPhysics");

    public RealPhysicsMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();

        // Registra configuracoes salvas em config/realphysics-common.toml
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, PhysicsConfig.SPEC, "realphysics-common.toml");

        modBus.addListener(this::onCommonSetup);
        modBus.addListener(this::onConfigLoad);
        modBus.addListener(this::onConfigReload);

        // Registra manipuladores de eventos fisicos do mundo
        MinecraftForge.EVENT_BUS.register(new PhysicsEventHandler());

        // Registra a tela de configuracoes dentro do menu Mods apenas no cliente
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientModEvents.registerConfigScreen());
    }

    private void onCommonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            PhysicsNetwork.register();
            PhysicsConfig.bake();
            LOGGER.info("RealPhysics 1.20.1 inicializado com sucesso!");
        });
    }

    private void onConfigLoad(final ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == PhysicsConfig.SPEC) {
            PhysicsConfig.bake();
        }
    }

    private void onConfigReload(final ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == PhysicsConfig.SPEC) {
            PhysicsConfig.bake();
        }
    }
}
