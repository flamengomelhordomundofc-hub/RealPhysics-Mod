package com.realphysics.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.realphysics.config.PhysicsConfig;
import com.realphysics.wind.WindManager;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.model.data.ModelData;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.Collection;
import java.util.List;

/**
 * Renderizador 3D interpolado de alta fluidez para todos os elementos do RealPhysics:
 * - Blocos fisicos rigidos em qualquer angulo 3D
 * - Animacoes fisicas de colocacao de blocos
 * - Fragmentos 3D com textura real do bloco e cor de bioma
 * - Vegetacao balancando dinamicamente ao vento
 * - Nuvens de poeira e faixas volumetricas de vento
 */
public class PhysicsRenderer {

    private static final Quaterniond TEMP_QUAT_D = new Quaterniond();
    private static final Quaternionf TEMP_QUAT_F = new Quaternionf();
    private static final Vector3d TEMP_VEC_D = new Vector3d();

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (!PhysicsConfig.physicsEnabled) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }

        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES
                && stage != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }

        PoseStack poseStack = event.getPoseStack();
        Camera camera = event.getCamera();
        Vec3 camPos = camera.getPosition();
        float partialTick = event.getPartialTick();
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();

        poseStack.pushPose();
        poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

        if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            renderRigidBodies(mc, level, poseStack, bufferSource, partialTick);
            renderPlacementAnimations(mc, level, poseStack, bufferSource, partialTick);
            renderDebrisParticles(mc, level, poseStack, bufferSource, partialTick);
            renderSwayingFoliage(mc, level, poseStack, bufferSource, partialTick);
            bufferSource.endBatch();
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            renderDustParticles(mc, level, poseStack, bufferSource, camera, partialTick);
            renderWindStreaks(mc, level, poseStack, bufferSource, camera, partialTick);
            bufferSource.endBatch();
        }

        poseStack.popPose();
    }

    private static void renderRigidBodies(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            float partialTick
    ) {
        Collection<ClientPhysicsManager.ClientRigidBody> bodies = ClientPhysicsManager.getRigidBodies();
        if (bodies.isEmpty()) {
            return;
        }

        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();

        for (ClientPhysicsManager.ClientRigidBody body : bodies) {
            float scale = body.getFadeScale();
            if (scale <= 0.01f) {
                continue;
            }

            double ix = Mth.lerp(partialTick, body.prevPos.x, body.currPos.x);
            double iy = Mth.lerp(partialTick, body.prevPos.y, body.currPos.y);
            double iz = Mth.lerp(partialTick, body.prevPos.z, body.currPos.z);

            body.prevRot.slerp(body.currRot, partialTick, TEMP_QUAT_D);
            TEMP_QUAT_F.set((float) TEMP_QUAT_D.x, (float) TEMP_QUAT_D.y, (float) TEMP_QUAT_D.z, (float) TEMP_QUAT_D.w);

            lightPos.set(Math.floor(ix), Math.floor(iy), Math.floor(iz));
            int light = LevelRenderer.getLightColor(level, lightPos);

            poseStack.pushPose();
            poseStack.translate(ix, iy, iz);
            poseStack.mulPose(TEMP_QUAT_F);
            poseStack.scale(scale, scale, scale);
            poseStack.translate(-0.5, -0.5, -0.5);

            dispatcher.renderSingleBlock(
                    body.blockState,
                    poseStack,
                    bufferSource,
                    light,
                    OverlayTexture.NO_OVERLAY,
                    ModelData.EMPTY,
                    null
            );

            poseStack.popPose();
        }
    }

    private static void renderPlacementAnimations(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            float partialTick
    ) {
        Collection<ClientPhysicsManager.PlacementAnim> anims = ClientPhysicsManager.getPlacementAnims();
        if (anims.isEmpty()) {
            return;
        }

        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();

        for (ClientPhysicsManager.PlacementAnim anim : anims) {
            float t = Mth.clamp((anim.age + partialTick * 0.05f) / anim.duration, 0.0f, 1.0f);
            // Curva de mola amortecida (assentamento fisico natural sem teleporte)
            float decay = (float) Math.exp(-6.5 * t);
            float spring = decay * (float) Math.cos(t * Math.PI * 2.5);

            float dropOffset = (1.0f - t) * (1.0f - t) * 0.16f;
            float scaleY = 1.0f - spring * 0.11f;
            float scaleXZ = 1.0f + spring * 0.055f + 0.004f;
            float tiltAngle = decay * (float) Math.sin(t * Math.PI * 3.0) * 0.07f;

            int light = LevelRenderer.getLightColor(level, anim.pos);

            poseStack.pushPose();
            poseStack.translate(
                    anim.pos.getX() + 0.5 + anim.face.getStepX() * dropOffset,
                    anim.pos.getY() + 0.5 + anim.face.getStepY() * dropOffset,
                    anim.pos.getZ() + 0.5 + anim.face.getStepZ() * dropOffset
            );

            TEMP_QUAT_F.identity().rotateXYZ(tiltAngle, 0.0f, -tiltAngle * 0.8f);
            poseStack.mulPose(TEMP_QUAT_F);
            poseStack.scale(scaleXZ, scaleY, scaleXZ);
            poseStack.translate(-0.5, -0.5, -0.5);

            dispatcher.renderSingleBlock(
                    anim.state,
                    poseStack,
                    bufferSource,
                    light,
                    OverlayTexture.NO_OVERLAY,
                    ModelData.EMPTY,
                    null
            );

            poseStack.popPose();
        }
    }

    private static void renderDebrisParticles(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            float partialTick
    ) {
        List<ClientPhysicsManager.DebrisParticle> list = ClientPhysicsManager.getDebrisParticles();
        if (list.isEmpty()) {
            return;
        }

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        for (int i = 0; i < list.size(); i++) {
            ClientPhysicsManager.DebrisParticle p = list.get(i);
            float remaining = p.maxAge - p.age;
            float fade = remaining < 0.75f ? Mth.clamp(remaining / 0.75f, 0.0f, 1.0f) : 1.0f;
            if (fade <= 0.02f) {
                continue;
            }

            double ix = Mth.lerp(partialTick, p.prevPos.x, p.pos.x);
            double iy = Mth.lerp(partialTick, p.prevPos.y, p.pos.y);
            double iz = Mth.lerp(partialTick, p.prevPos.z, p.pos.z);

            p.prevRot.slerp(p.rot, partialTick, TEMP_QUAT_D);
            TEMP_QUAT_F.set((float) TEMP_QUAT_D.x, (float) TEMP_QUAT_D.y, (float) TEMP_QUAT_D.z, (float) TEMP_QUAT_D.w);

            mpos.set(Math.floor(ix), Math.floor(iy), Math.floor(iz));
            int light = LevelRenderer.getLightColor(level, mpos);

            TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(p.state);
            float u0 = Mth.lerp(p.uvOffsetU, sprite.getU0(), sprite.getU1());
            float u1 = Mth.lerp(Math.min(1.0f, p.uvOffsetU + p.uvSpan), sprite.getU0(), sprite.getU1());
            float v0 = Mth.lerp(p.uvOffsetV, sprite.getV0(), sprite.getV1());
            float v1 = Mth.lerp(Math.min(1.0f, p.uvOffsetV + p.uvSpan), sprite.getV0(), sprite.getV1());

            int tint = mc.getBlockColors().getColor(p.state, level, mpos, 0);
            float r = tint == -1 ? 1.0f : ((tint >> 16) & 0xFF) / 255.0f;
            float g = tint == -1 ? 1.0f : ((tint >> 8) & 0xFF) / 255.0f;
            float b = tint == -1 ? 1.0f : (tint & 0xFF) / 255.0f;

            float hx = p.sizeX * 0.5f * fade;
            float hy = p.sizeY * 0.5f * fade;
            float hz = p.sizeZ * 0.5f * fade;

            poseStack.pushPose();
            poseStack.translate(ix, iy, iz);
            poseStack.mulPose(TEMP_QUAT_F);

            Matrix4f poseMat = poseStack.last().pose();
            Matrix3f normMat = poseStack.last().normal();

            if (p.isLeaf) {
                // Carta 3D fina de folha visivel dos dois lados
                drawQuad(vc, poseMat, normMat,
                        -hx, 0, -hz, -hx, 0, hz, hx, 0, hz, hx, 0, -hz,
                        u0, v0, u1, v1, r, g, b, 1.0f, light, 0, 1, 0);
            } else {
                // Cuboide 3D completo com sombreamento direcional realista em cada face
                drawTexturedBox(vc, poseMat, normMat, hx, hy, hz, u0, v0, u1, v1, r, g, b, 1.0f, light);
            }

            poseStack.popPose();
        }
    }

    private static void renderSwayingFoliage(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            float partialTick
    ) {
        if (!PhysicsConfig.foliageWind || PhysicsConfig.windIntensity <= 0.05) {
            return;
        }
        Collection<ClientPhysicsManager.SwayingFoliage> items = ClientPhysicsManager.getSwayingFoliage();
        if (items.isEmpty()) {
            return;
        }

        float windStr = WindManager.getClientStrength() + WindManager.getClientGust();
        if (windStr < 0.12f) {
            return;
        }

        float dirX = WindManager.getClientDirX();
        float dirZ = WindManager.getClientDirZ();
        double time = WindManager.getClientTimeSeconds() + partialTick * 0.05;

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));

        for (ClientPhysicsManager.SwayingFoliage f : items) {
            int light = LevelRenderer.getLightColor(level, f.pos);
            TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(f.state);

            int tint = mc.getBlockColors().getColor(f.state, level, f.pos, 0);
            float r = tint == -1 ? 1.0f : ((tint >> 16) & 0xFF) / 255.0f;
            float g = tint == -1 ? 1.0f : ((tint >> 8) & 0xFF) / 255.0f;
            float b = tint == -1 ? 1.0f : (tint & 0xFF) / 255.0f;

            float wave1 = (float) Math.sin(time * (2.6 + windStr * 0.65) + f.phaseOffset);
            float wave2 = (float) Math.cos(time * 1.9 + f.phaseOffset * 1.7) * 0.35f;
            float bend = Math.min(0.42f, (0.07f + windStr * 0.085f) * (0.65f + 0.55f * (wave1 + wave2)));

            float bx = f.pos.getX() + 0.5f;
            float by = f.pos.getY();
            float bz = f.pos.getZ() + 0.5f;

            float swayX = dirX * bend;
            float swayZ = dirZ * bend;

            Matrix4f poseMat = poseStack.last().pose();
            Matrix3f normMat = poseStack.last().normal();

            if (f.isLeaves) {
                // Ramos de folhas balancando nas bordas das arvores
                float u0 = Mth.lerp(0.15f, sprite.getU0(), sprite.getU1());
                float u1 = Mth.lerp(0.85f, sprite.getU0(), sprite.getU1());
                float v0 = Mth.lerp(0.15f, sprite.getV0(), sprite.getV1());
                float v1 = Mth.lerp(0.85f, sprite.getV0(), sprite.getV1());
                float yBase = by + 0.12f;
                float yTop = by + 0.96f;
                float w = 0.44f;

                drawQuad(vc, poseMat, normMat,
                        bx - w, yBase, bz - w,
                        bx + w, yBase, bz + w,
                        bx + w + swayX, yTop, bz + w + swayZ,
                        bx - w + swayX, yTop, bz - w + swayZ,
                        u0, v1, u1, v0, r * 0.92f, g * 0.92f, b * 0.92f, 1.0f, light, 0, 1, 0);
            } else {
                // Grama, flores e plantacoes inclinando suavemente na direcao do vento
                float u0 = sprite.getU0();
                float u1 = sprite.getU1();
                float v0 = sprite.getV0();
                float v1 = sprite.getV1();
                float w = 0.38f;
                float h = 0.82f;

                drawQuad(vc, poseMat, normMat,
                        bx - w, by, bz - w,
                        bx + w, by, bz + w,
                        bx + w + swayX, by + h, bz + w + swayZ,
                        bx - w + swayX, by + h, bz - w + swayZ,
                        u0, v1, u1, v0, r, g, b, 1.0f, light, 0, 1, 0);

                drawQuad(vc, poseMat, normMat,
                        bx - w, by, bz + w,
                        bx + w, by, bz - w,
                        bx + w + swayX, by + h, bz - w + swayZ,
                        bx - w + swayX, by + h, bz + w + swayZ,
                        u0, v1, u1, v0, r * 0.95f, g * 0.95f, b * 0.95f, 1.0f, light, 0, 1, 0);
            }
        }
    }

    private static void renderDustParticles(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            Camera camera,
            float partialTick
    ) {
        List<ClientPhysicsManager.DustParticle> list = ClientPhysicsManager.getDustParticles();
        if (list.isEmpty()) {
            return;
        }

        TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper()
                .getParticleIcon(Blocks.SNOW_BLOCK.defaultBlockState());
        float u0 = Mth.lerp(0.2f, sprite.getU0(), sprite.getU1());
        float u1 = Mth.lerp(0.8f, sprite.getU0(), sprite.getU1());
        float v0 = Mth.lerp(0.2f, sprite.getV0(), sprite.getV1());
        float v1 = Mth.lerp(0.8f, sprite.getV0(), sprite.getV1());

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS));
        Quaternionf camRot = camera.rotation();
        Vector3f right = new Vector3f(1, 0, 0).rotate(camRot);
        Vector3f up = new Vector3f(0, 1, 0).rotate(camRot);

        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        Matrix4f poseMat = poseStack.last().pose();
        Matrix3f normMat = poseStack.last().normal();

        for (int i = 0; i < list.size(); i++) {
            ClientPhysicsManager.DustParticle d = list.get(i);
            float t = Mth.clamp(d.age / d.maxAge, 0.0f, 1.0f);
            float alpha = d.baseAlpha * (1.0f - t) * Math.min(1.0f, t * 5.0f);
            if (alpha <= 0.01f) {
                continue;
            }

            float size = Mth.lerp(t, d.startSize, d.endSize) * 0.5f;
            float ix = (float) Mth.lerp(partialTick, d.prevPos.x, d.pos.x);
            float iy = (float) Mth.lerp(partialTick, d.prevPos.y, d.pos.y);
            float iz = (float) Mth.lerp(partialTick, d.prevPos.z, d.pos.z);

            mpos.set(Math.floor(ix), Math.floor(iy), Math.floor(iz));
            int light = LevelRenderer.getLightColor(level, mpos);

            float rx = right.x * size, ry = right.y * size, rz = right.z * size;
            float ux = up.x * size, uy = up.y * size, uz = up.z * size;

            drawQuad(vc, poseMat, normMat,
                    ix - rx - ux, iy - ry - uy, iz - rz - uz,
                    ix + rx - ux, iy + ry - uy, iz + rz - uz,
                    ix + rx + ux, iy + ry + uy, iz + rz + uz,
                    ix - rx + ux, iy - ry + uy, iz - rz + uz,
                    u0, v0, u1, v1, d.r, d.g, d.b, alpha, light, 0, 1, 0);
        }
    }

    private static void renderWindStreaks(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            Camera camera,
            float partialTick
    ) {
        List<ClientPhysicsManager.WindStreak> streaks = ClientPhysicsManager.getWindStreaks();
        if (streaks.isEmpty()) {
            return;
        }

        TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper()
                .getParticleIcon(Blocks.SNOW_BLOCK.defaultBlockState());
        float u0 = Mth.lerp(0.25f, sprite.getU0(), sprite.getU1());
        float u1 = Mth.lerp(0.75f, sprite.getU0(), sprite.getU1());
        float v0 = Mth.lerp(0.25f, sprite.getV0(), sprite.getV1());
        float v1 = Mth.lerp(0.75f, sprite.getV0(), sprite.getV1());

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS));
        Vec3 camPos = camera.getPosition();
        Matrix4f poseMat = poseStack.last().pose();
        Matrix3f normMat = poseStack.last().normal();
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        for (int i = 0; i < streaks.size(); i++) {
            ClientPhysicsManager.WindStreak s = streaks.get(i);
            float lifeT = Mth.clamp(s.age / s.maxAge, 0.0f, 1.0f);
            float envelope = (float) Math.sin(lifeT * Math.PI);
            float baseAlpha = s.maxAlpha * envelope;
            if (baseAlpha <= 0.01f) {
                continue;
            }

            int segCount = s.points.size() - 1;
            for (int k = 0; k < segCount; k++) {
                Vector3d p0Prev = s.prevPoints.get(k);
                Vector3d p0Curr = s.points.get(k);
                Vector3d p1Prev = s.prevPoints.get(k + 1);
                Vector3d p1Curr = s.points.get(k + 1);

                double x0 = Mth.lerp(partialTick, p0Prev.x, p0Curr.x);
                double y0 = Mth.lerp(partialTick, p0Prev.y, p0Curr.y);
                double z0 = Mth.lerp(partialTick, p0Prev.z, p0Curr.z);

                double x1 = Mth.lerp(partialTick, p1Prev.x, p1Curr.x);
                double y1 = Mth.lerp(partialTick, p1Prev.y, p1Curr.y);
                double z1 = Mth.lerp(partialTick, p1Prev.z, p1Curr.z);

                TEMP_VEC_D.set(x1 - x0, y1 - y0, z1 - z0);
                if (TEMP_VEC_D.lengthSquared() < 1e-6) {
                    continue;
                }
                Vector3d toCam = new Vector3d(camPos.x - x0, camPos.y - y0, camPos.z - z0);
                Vector3d side = new Vector3d();
                TEMP_VEC_D.cross(toCam, side);
                if (side.lengthSquared() < 1e-6) {
                    side.set(0, 1, 0);
                } else {
                    side.normalize();
                }

                float frac0 = 1.0f - (float) k / segCount;
                float frac1 = 1.0f - (float) (k + 1) / segCount;
                float w0 = s.width * (float) Math.sin(frac0 * Math.PI);
                float w1 = s.width * (float) Math.sin(frac1 * Math.PI);
                float segAlpha = baseAlpha * (0.5f * (frac0 + frac1));

                mpos.set(Math.floor(x0), Math.floor(y0), Math.floor(z0));
                int light = LevelRenderer.getLightColor(level, mpos);

                drawQuad(vc, poseMat, normMat,
                        (float) (x0 - side.x * w0), (float) (y0 - side.y * w0), (float) (z0 - side.z * w0),
                        (float) (x0 + side.x * w0), (float) (y0 + side.y * w0), (float) (z0 + side.z * w0),
                        (float) (x1 + side.x * w1), (float) (y1 + side.y * w1), (float) (z1 + side.z * w1),
                        (float) (x1 - side.x * w1), (float) (y1 - side.y * w1), (float) (z1 - side.z * w1),
                        u0, v0, u1, v1, 0.92f, 0.96f, 1.0f, segAlpha, light, 0, 1, 0);
            }
        }
    }

    private static void drawTexturedBox(
            VertexConsumer vc, Matrix4f poseMat, Matrix3f normMat,
            float hx, float hy, float hz,
            float u0, float v0, float u1, float v1,
            float r, float g, float b, float a, int light
    ) {
        // Topo (+Y)
        drawQuad(vc, poseMat, normMat,
                -hx, hy, -hz, -hx, hy, hz, hx, hy, hz, hx, hy, -hz,
                u0, v0, u1, v1, r, g, b, a, light, 0, 1, 0);
        // Base (-Y)
        drawQuad(vc, poseMat, normMat,
                -hx, -hy, hz, -hx, -hy, -hz, hx, -hy, -hz, hx, -hy, hz,
                u0, v0, u1, v1, r * 0.58f, g * 0.58f, b * 0.58f, a, light, 0, -1, 0);
        // Frente (+Z)
        drawQuad(vc, poseMat, normMat,
                -hx, -hy, hz, hx, -hy, hz, hx, hy, hz, -hx, hy, hz,
                u0, v0, u1, v1, r * 0.84f, g * 0.84f, b * 0.84f, a, light, 0, 0, 1);
        // Tras (-Z)
        drawQuad(vc, poseMat, normMat,
                hx, -hy, -hz, -hx, -hy, -hz, -hx, hy, -hz, hx, hy, -hz,
                u0, v0, u1, v1, r * 0.84f, g * 0.84f, b * 0.84f, a, light, 0, 0, -1);
        // Direita (+X)
        drawQuad(vc, poseMat, normMat,
                hx, -hy, hz, hx, -hy, -hz, hx, hy, -hz, hx, hy, hz,
                u0, v0, u1, v1, r * 0.72f, g * 0.72f, b * 0.72f, a, light, 1, 0, 0);
        // Esquerda (-X)
        drawQuad(vc, poseMat, normMat,
                -hx, -hy, -hz, -hx, -hy, hz, -hx, hy, hz, -hx, hy, -hz,
                u0, v0, u1, v1, r * 0.72f, g * 0.72f, b * 0.72f, a, light, -1, 0, 0);
    }

    private static void drawQuad(
            VertexConsumer vc, Matrix4f poseMat, Matrix3f normMat,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float u0, float v0, float u1, float v1,
            float r, float g, float b, float a,
            int light, float nx, float ny, float nz
    ) {
        vc.vertex(poseMat, x0, y0, z0).color(r, g, b, a).uv(u0, v0)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normMat, nx, ny, nz).endVertex();
        vc.vertex(poseMat, x1, y1, z1).color(r, g, b, a).uv(u1, v0)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normMat, nx, ny, nz).endVertex();
        vc.vertex(poseMat, x2, y2, z2).color(r, g, b, a).uv(u1, v1)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normMat, nx, ny, nz).endVertex();
        vc.vertex(poseMat, x3, y3, z3).color(r, g, b, a).uv(u0, v1)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normMat, nx, ny, nz).endVertex();
    }
          }
