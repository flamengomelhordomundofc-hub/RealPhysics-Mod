package com.realphysics.client;

import com.realphysics.config.PhysicsConfig;
import com.realphysics.network.PhysicsNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.Function;

public class PhysicsConfigScreen extends Screen {

    private final Screen parent;

    public PhysicsConfigScreen(Screen parent) {
        super(Component.translatable("realphysics.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();

        int colW = Math.min(156, Math.max(120, (this.width - 28) / 2));
        int gap = 8;
        int leftX = this.width / 2 - colW - (gap / 2);
        int rightX = this.width / 2 + (gap / 2);

        int rowStep = this.height < 250 ? 21 : 23;
        int startY = this.height < 250 ? 26 : 32;
        int btnH = 20;

        // ==================== COLUNA ESQUERDA ====================

        // 1. Ativar / Desativar Fisica
        addRenderableWidget(Button.builder(
                toggleLabel("realphysics.config.enabled", PhysicsConfig.physicsEnabled),
                btn -> {
                    PhysicsConfig.physicsEnabled = !PhysicsConfig.physicsEnabled;
                    btn.setMessage(toggleLabel("realphysics.config.enabled", PhysicsConfig.physicsEnabled));
                }
        ).bounds(leftX, startY, colW, btnH).build());

        // 2. Intensidade da Gravidade (0.1x a 3.0x)
        addRenderableWidget(new PhysicsSlider(
                leftX, startY + rowStep, colW, btnH,
                0.1, 3.0, 0.1, PhysicsConfig.gravityScale,
                v -> PhysicsConfig.gravityScale = v,
                v -> Component.translatable("realphysics.config.gravity")
                        .append(String.format(Locale.ROOT, ": %.1fx", v))
        ));

        // 3. Intensidade do Vento (0.0x a 3.0x)
        addRenderableWidget(new PhysicsSlider(
                leftX, startY + rowStep * 2, colW, btnH,
                0.0, 3.0, 0.1, PhysicsConfig.windIntensity,
                v -> PhysicsConfig.windIntensity = v,
                v -> Component.translatable("realphysics.config.wind_intensity")
                        .append(String.format(Locale.ROOT, ": %.1fx", v))
        ));

        // 4. Quantidade de Particulas (0% a 250%)
        addRenderableWidget(new PhysicsSlider(
                leftX, startY + rowStep * 3, colW, btnH,
                0.0, 2.5, 0.1, PhysicsConfig.particleAmount,
                v -> PhysicsConfig.particleAmount = v,
                v -> Component.translatable("realphysics.config.particle_amount")
                        .append(": " + Math.round(v * 100.0) + "%")
        ));

        // 5. Distancia Maxima de Simulacao (16 a 128 blocos)
        addRenderableWidget(new PhysicsSlider(
                leftX, startY + rowStep * 4, colW, btnH,
                16.0, 128.0, 4.0, PhysicsConfig.simulationDistance,
                v -> PhysicsConfig.simulationDistance = (int) Math.round(v),
                v -> Component.translatable("realphysics.config.sim_distance")
                        .append(": " + Math.round(v) + " ")
                        .append(Component.translatable("realphysics.config.blocks_unit"))
        ));

        // 6. Quantidade Maxima de Objetos Fisicos (20 a 500)
        addRenderableWidget(new PhysicsSlider(
                leftX, startY + rowStep * 5, colW, btnH,
                20.0, 500.0, 10.0, PhysicsConfig.maxPhysicsBodies,
                v -> PhysicsConfig.maxPhysicsBodies = (int) Math.round(v),
                v -> Component.translatable("realphysics.config.max_bodies")
                        .append(": " + Math.round(v))
        ));

        // ==================== COLUNA DIREITA ====================

        // 7. Qualidade da Fisica (Baixa / Media / Alta / Ultra)
        addRenderableWidget(Button.builder(
                qualityLabel(),
                btn -> {
                    PhysicsConfig.physicsQuality = PhysicsConfig.physicsQuality.next();
                    btn.setMessage(qualityLabel());
                }
        ).bounds(rightX, startY, colW, btnH).build());

        // 8. Ativar / Desativar Desmoronamentos
        addRenderableWidget(Button.builder(
                toggleLabel("realphysics.config.collapses", PhysicsConfig.structuralCollapse),
                btn -> {
                    PhysicsConfig.structuralCollapse = !PhysicsConfig.structuralCollapse;
                    btn.setMessage(toggleLabel("realphysics.config.collapses", PhysicsConfig.structuralCollapse));
                }
        ).bounds(rightX, startY + rowStep, colW, btnH).build());

        // 9. Animacao Fisica ao Colocar Blocos
        addRenderableWidget(Button.builder(
                toggleLabel("realphysics.config.placement_anim", PhysicsConfig.placementAnimation),
                btn -> {
                    PhysicsConfig.placementAnimation = !PhysicsConfig.placementAnimation;
                    btn.setMessage(toggleLabel("realphysics.config.placement_anim", PhysicsConfig.placementAnimation));
                }
        ).bounds(rightX, startY + rowStep * 2, colW, btnH).build());

        // 10. Interacao com Agua
        addRenderableWidget(Button.builder(
                toggleLabel("realphysics.config.water_physics", PhysicsConfig.waterInteraction),
                btn -> {
                    PhysicsConfig.waterInteraction = !PhysicsConfig.waterInteraction;
                    btn.setMessage(toggleLabel("realphysics.config.water_physics", PhysicsConfig.waterInteraction));
                }
        ).bounds(rightX, startY + rowStep * 3, colW, btnH).build());

        // 11. Vegetacao ao Vento
        addRenderableWidget(Button.builder(
                toggleLabel("realphysics.config.foliage_wind", PhysicsConfig.foliageWind),
                btn -> {
                    PhysicsConfig.foliageWind = !PhysicsConfig.foliageWind;
                    btn.setMessage(toggleLabel("realphysics.config.foliage_wind", PhysicsConfig.foliageWind));
                }
        ).bounds(rightX, startY + rowStep * 4, colW, btnH).build());

        // 12. Otimizacao de Sono
        addRenderableWidget(Button.builder(
                toggleLabel("realphysics.config.sleep_optimization", PhysicsConfig.sleepOptimization),
                btn -> {
                    PhysicsConfig.sleepOptimization = !PhysicsConfig.sleepOptimization;
                    btn.setMessage(toggleLabel("realphysics.config.sleep_optimization", PhysicsConfig.sleepOptimization));
                }
        ).bounds(rightX, startY + rowStep * 5, colW, btnH).build());

        // ==================== BOTOES DE ACAO INFERIORES ====================

        int totalW = colW * 2 + gap;
        int actionGap = 6;
        int actionBtnW = (totalW - actionGap * 2) / 3;
        int actionY = Math.max(startY + rowStep * 6 + 4, this.height - 48);
        int saveY = Math.max(actionY + 23, this.height - 24);

        // Modo PC Fraco / Desempenho
        addRenderableWidget(Button.builder(
                Component.translatable("realphysics.config.low_end_preset").withStyle(ChatFormatting.YELLOW),
                btn -> {
                    PhysicsConfig.applyLowEndPreset();
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null) {
                        mc.player.displayClientMessage(Component.translatable("realphysics.msg.low_end_applied"), true);
                    }
                    this.rebuildWidgets();
                }
        ).bounds(leftX, actionY, actionBtnW, btnH).build());

        // Restaurar Padroes
        addRenderableWidget(Button.builder(
                Component.translatable("realphysics.config.reset_defaults"),
                btn -> {
                    PhysicsConfig.resetDefaults();
                    this.rebuildWidgets();
                }
        ).bounds(leftX + actionBtnW + actionGap, actionY, actionBtnW, btnH).build());

        // Limpar Objetos Fisicos
        addRenderableWidget(Button.builder(
                Component.translatable("realphysics.config.clear_objects").withStyle(ChatFormatting.RED),
                btn -> {
                    ClientPhysicsManager.handleClearAll();
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.getConnection() != null) {
                        PhysicsNetwork.sendClearRequestToServer();
                    }
                    if (mc.player != null) {
                        mc.player.displayClientMessage(Component.translatable("realphysics.msg.cleared"), true);
                    }
                }
        ).bounds(leftX + (actionBtnW + actionGap) * 2, actionY, actionBtnW, btnH).build());

        // Salvar e Voltar
        int saveW = Math.min(200, totalW);
        addRenderableWidget(Button.builder(
                Component.translatable("realphysics.config.save_close").withStyle(ChatFormatting.GREEN),
                btn -> this.onClose()
        ).bounds(this.width / 2 - saveW / 2, saveY, saveW, btnH).build());
    }

    private Component toggleLabel(String key, boolean enabled) {
        return Component.translatable(key)
                .append(": ")
                .append(Component.translatable(enabled ? "realphysics.config.on" : "realphysics.config.off")
                        .withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    private Component qualityLabel() {
        return Component.translatable("realphysics.config.quality")
                .append(": ")
                .append(Component.translatable(PhysicsConfig.physicsQuality.translationKey())
                        .withStyle(ChatFormatting.AQUA));
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics);
        guiGraphics.drawCenteredString(this.font, this.title, this.width / 2, 10, 0xFFFFFF);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        PhysicsConfig.saveToDisk();
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    private static final class PhysicsSlider extends AbstractSliderButton {
        private final double min;
        private final double max;
        private final double step;
        private final DoubleConsumer onChange;
        private final Function<Double, Component> labelProvider;

        public PhysicsSlider(
                int x, int y, int width, int height,
                double min, double max, double step, double currentValue,
                DoubleConsumer onChange,
                Function<Double, Component> labelProvider
        ) {
            super(x, y, width, height, Component.empty(), clamp01((currentValue - min) / (max - min)));
            this.min = min;
            this.max = max;
            this.step = step;
            this.onChange = onChange;
            this.labelProvider = labelProvider;
            this.updateMessage();
        }

        private double getSnappedValue() {
            double raw = min + this.value * (max - min);
            double snapped = min + Math.round((raw - min) / step) * step;
            return Math.max(min, Math.min(max, snapped));
        }

        @Override
        protected void updateMessage() {
            this.setMessage(labelProvider.apply(getSnappedValue()));
        }

        @Override
        protected void applyValue() {
            onChange.accept(getSnappedValue());
        }

        private static double clamp01(double v) {
            return Math.max(0.0, Math.min(1.0, v));
        }
    }
    }
