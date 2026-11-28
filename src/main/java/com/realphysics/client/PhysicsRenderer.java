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
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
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
 * - Blocos fisicos rigidos em qualquer angulo 3D (com deformacao gelatinosa na Slime)
 * - Luminarias penduradas balancando em pendulo 3D com o vento
 * - Animacoes fisicas de colocacao de blocos
 * - Fragmentos 3D e pedacos viscosos de Slime grudados em paredes/tetos/entidades + fios pegajosos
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
            renderSwayingLanterns(mc, level, poseStack, bufferSource, partialTick);
            renderPlacementAnimations(mc, level, poseStack, bufferSource, partialTick);
            renderDebrisParticles(mc, level, poseStack, bufferSource, partialTick);
            renderSwayingFoliage(mc, level, poseStack, bufferSource, partialTick);
            bufferSource.endBatch();
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            renderSlimeStrands(mc, level, poseStack, bufferSource, camera, partialTick);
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
        double time = WindManager.getClientTimeSeconds() + partialTick * 0.05;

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

            float sx = scale, sy = scale, sz = scale;
            if (body.isSlime) {
                // Efeito gelatinoso (squash-and-stretch) ao quicar ou grudar
                float wobble = (float) Math.sin(time * 16.0 + body.id) * (0.045f + body.squishEnergy * 0.14f);
                sy = scale * (1.0f - wobble);
                sx = scale * (1.0f + wobble * 0.55f);
                sz = scale * (1.0f + wobble * 0.55f);
            }

            poseStack.pushPose();
            poseStack.translate(ix, iy, iz);
            poseStack.mulPose(TEMP_QUAT_F);
            poseStack.scale(sx, sy, sz);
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

    /**
     * Renderiza luminarias penduradas (Lampiao e Lampiao das Almas) girando pelo gancho superior em 3D!
     */
    private static void renderSwayingLanterns(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            float partialTick
    ) {
        Collection<ClientPhysicsManager.SwayingLantern> lanterns = ClientPhysicsManager.getSwayingLanterns();
        if (lanterns.isEmpty()) {
            return;
        }

        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        VertexConsumer vc = bufferSource.getBuffer(RenderType.cutout());

        for (ClientPhysicsManager.SwayingLantern l : lanterns) {
            BakedModel model = ClientModEvents.getOriginalLanternModel(l.state);
            if (model == null) {
                model = dispatcher.getBlockModel(l.state);
            }

            float ax = Mth.lerp(partialTick, l.prevAngleX, l.angleX);
            float az = Mth.lerp(partialTick, l.prevAngleZ, l.angleZ);
            int light = LevelRenderer.getLightColor(level, l.pos);

            poseStack.pushPose();
            // Pivo exato no ponto superior central onde a corrente prende no teto/bloco acima
            poseStack.translate(l.pos.getX() + 0.5, l.pos.getY() + 1.0, l.pos.getZ() + 0.5);
            TEMP_QUAT_F.identity().rotateXYZ(ax, 0.0f, az);
            poseStack.mulPose(TEMP_QUAT_F);
            poseStack.translate(-0.5, -1.0, -0.5);

            dispatcher.getModelRenderer().renderModel(
                    poseStack.last(),
                    vc,
                    l.state,
                    model,
                    1.0f, 1.0f, 1.0f,
                    light,
                    OverlayTexture.NO_OVERLAY,
                    ModelData.EMPTY,
                    RenderType.cutout()
            );

            poseStack.popPose();
        }
    }

    /**
     * Desenha fios verdes elasticos e pegajosos ligando blocos de Slime proximos a paredes, tetos ou outros blocos!
     */
    private static void renderSlimeStrands(
            Minecraft mc,
            ClientLevel level,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            Camera camera,
            float partialTick
    ) {
        Collection<ClientPhysicsManager.ClientRigidBody> bodies = ClientPhysicsManager.getRigidBodies();
        if (bodies.isEmpty()) {
            return;
        }

        TextureAtlasSprite sprite = mc.getBlockRenderer().getBlockModelShaper()
                .getParticleIcon(Blocks.SLIME_BLOCK.defaultBlockState());
        float u0 = Mth.lerp(0.2f, sprite.getU0(), sprite.getU1());
        float u1 = Mth.lerp(0.8f, sprite.getU0(), sprite.getU1());
        float v0 = Mth.lerp(0.2f, sprite.getV0(), sprite.getV1());
        float v1 = Mth.lerp(0.8f, sprite.getV0(), sprite.getV1());

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS));
        Vec3 camPos = camera.getPosition();
        Matrix4f poseMat = poseStack.last().pose();
        Matrix3f normMat = poseStack.last().normal();
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        int[][] offsets = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

        for (ClientPhysicsManager.ClientRigidBody slime : bodies) {
            if (!slime.isSlime) {
                continue;
            }
            double sx = Mth.lerp(partialTick, slime.prevPos.x, slime.currPos.x);
            double sy = Mth.lerp(partialTick, slime.prevPos.y, slime.currPos.y);
            double sz = Mth.lerp(partialTick, slime.prevPos.z, slime.currPos.z);

            mpos.set(Math.floor(sx), Math.floor(sy), Math.floor(sz));
            int light = LevelRenderer.getLightColor(level, mpos);

            // 1. Fios grudentos agarrando outros blocos fisicos proximos
            for (ClientPhysicsManager.ClientRigidBody other : bodies) {
                if (other == slime) {
                    continue;
                }
                double ox = Mth.lerp(partialTick, other.prevPos.x, other.currPos.x);
                double oy = Mth.lerp(partialTick, other.prevPos.y, other.currPos.y);
                double oz = Mth.lerp(partialTick, other.prevPos.z, other.currPos.z);
                double distSq = (ox - sx) * (ox - sx) + (oy - sy) * (oy - sy) + (oz - sz) * (oz - sz);
                if (distSq < 2.25 && distSq > 0.04) {
                    float dist = (float) Math.sqrt(distSq);
                    float thickness = Mth.clamp(0.11f * (1.55f - dist), 0.025f, 0.11f);
                    drawStrand(vc, poseMat, normMat, camPos, sx, sy, sz, ox, oy, oz, thickness, u0, v0, u1, v1, light);
                }
            }

            // 2. Fios grudentos colando nas paredes/teto adjacentes
            int bx = (int) Math.floor(sx);
            int by = (int) Math.floor(sy);
            int bz = (int) Math.floor(sz);
            for (int[] off : offsets) {
                mpos.set(bx + off[0], by + off[1], bz + off[2]);
                if (level.isLoaded(mpos) && level.getBlockState(mpos).blocksMotion()) {
                    double ax = bx + 0.5 + off[0] * 0.52;
                    double ay = by + 0.5 + off[1] * 0.52;
                    double az = bz + 0.5 + off[2] * 0.52;
                    double dSq = (ax - sx) * (ax - sx) + (ay - sy) * (ay - sy) + (az - sz) * (az - sz);
                    if (dSq < 1.35) {
                        drawStrand(vc, poseMat, normMat, camPos, sx, sy, sz, ax, ay, az, 0.065f, u0, v0, u1, v1, light);
                    }
                }
            }
        }
    }

    private static void drawStrand(
            VertexConsumer vc, Matrix4f poseMat, Matrix3f normMat, Vec3 camPos,
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            float halfWidth,
            float u0, float v0, float u1, float v1, int light
    ) {
        TEMP_VEC_D.set(x1 - x0, y1 - y0, z1 - z0);
        if (TEMP_VEC_D.lengthSquared() < 1e-5) {
            return;
        }
        Vector3d toCam = new Vector3d(camPos.x - x0, camPos.y - y0, camPos.z - z0);
        Vector3d side = new Vector3d();
        TEMP_VEC_D.cross(toCam, side);
        if (side.lengthSquared() < 1e-5) {
            side.set(0, 1, 0);
        } else {
            side.normalize();
        }
        double sx = side.x * halfWidth;
        double sy = side.y * halfWidth;
        double sz = side.z * halfWidth;

        drawQuad(vc, poseMat, normMat,
                (float) (x0 - sx), (float) (y0 - sy), (float) (z0 - sz),
                (float) (x0 + sx), (float) (y0 + sy), (float) (z0 + sz),
                (float) (x1 + sx), (float) (y1 + sy), (float) (z1 + sz),
                (float) (x1 - sx), (float) (y1 - sy), (float) (z1 - sz),
                u0, v0, u1, v1, 0.45f, 0.92f, 0.38f, 0.72f, light, 0, 1, 0);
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

        VertexConsumer opaqueVc = bufferSource.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        VertexConsumer slimeVc = bufferSource.getBuffer(RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS));
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        double time = WindManager.getClientTimeSeconds() + partialTick * 0.05;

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

            if (p.isSlime && p.stuck) {
                // Pedaco de slime achatado e gelatinoso colado na parede, teto, chao ou entidade!
                float jiggle = 1.0f + (float) Math.sin(time * 14.0 + p.uvOffsetU * 12.0) * (0.06f + p.squishAmount * 0.18f);
                if (Math.abs(p.stuckNormal.y) > 0.5) {
                    hx *= 1.45f * jiggle;
                    hz *= 1.45f * jiggle;
                    hy *= 0.42f / jiggle;
                } else if (Math.abs(p.stuckNormal.x) > 0.5) {
                    hx *= 0.42f / jiggle;
                    hy *= 1.55f * jiggle;
                    hz *= 1.35f * jiggle;
                } else {
                    hz *= 0.42f / jiggle;
                    hy *= 1.55f * jiggle;
                    hx *= 1.35f * jiggle;
                }
            } else {
                poseStack.mulPose(TEMP_QUAT_F);
            }

            Matrix4f poseMat = poseStack.last().pose();
            Matrix3f normMat = poseStack.last().normal();

            if (p.isLeaf) {
                drawQuad(opaqueVc, poseMat, normMat,
                        -hx, 0, -hz, -hx, 0, hz, hx, 0, hz, hx, 0, -hz,
                        u0, v0, u1, v1, r, g, b, 1.0f, light, 0, 1, 0);
            } else if (p.isSlime) {
                drawTexturedBox(slimeVc, poseMat, normMat, hx, hy, hz, u0, v0, u1, v1, r, g, b, 0.84f, light);
            } else {
                drawTexturedBox(opaqueVc, poseMat, normMat, hx, hy, hz, u0, v0, u1, v1, r, g, b, 1.0f, light);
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
        drawQuad(vc, poseMat, normMat,
                -hx, hy, -hz, -hx, hy, hz, hx, hy, hz, hx, hy, -hz,
                u0, v0, u1, v1, r, g, b, a, light, 0, 1, 0);
        drawQuad(vc, poseMat, normMat,
                -hx, -hy, hz, -hx, -hy, -hz, hx, -hy, -hz, hx, -hy, hz,
                u0, v0, u1, v1, r * 0.58f, g * 0.58f, b * 0.58f, a, light, 0, -1, 0);
        drawQuad(vc, poseMat, normMat,
                -hx, -hy, hz, hx, -hy, hz, hx, hy, hz, -hx, hy, hz,
                u0, v0, u1, v1, r * 0.84f, g * 0.84f, b * 0.84f, a, light, 0, 0, 1);
        drawQuad(vc, poseMat, normMat,
                hx, -hy, -hz, -hx, -hy, -hz, -hx, hy, -hz, hx, hy, -hz,
                u0, v0, u1, v1, r * 0.84f, g * 0.84f, b * 0.84f, a, light, 0, 0, -1);
        drawQuad(vc, poseMat, normMat,
                hx, -hy, hz, hx, -hy, -hz, hx, hy, -hz, hx, hy, hz,
                u0, v0, u1, v1, r * 0.72f, g * 0.72f, b * 0.72f, a, light, 1, 0, 0);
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
