package net.rasanovum.viaromana.client.render;

//? if <26.1 {
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
//?}
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
//? if >=26.1 {
/*import net.minecraft.client.renderer.rendertype.RenderTypes;
*///?}
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.rosetta.loaders.Platform;
import net.rasanovum.rosetta.client.render.VertexEmitter;
import net.rasanovum.viaromana.util.PathUtils;

import java.util.*;
import java.util.function.Function;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public class RenderUtil {
    private static RenderType translucentEmissive(ResourceLocation texture) {
        //? if >=26.1 {
        /*return RenderTypes.entityTranslucentEmissive(texture);
        *///?} else {
        //? if <1.19 {
        /*return RenderType.entityTranslucent(texture);
        *///?} else {
        return RenderType.entityTranslucentEmissive(texture);
        //?}
        //?}
    }

    private static RenderType textSeeThrough(ResourceLocation texture) {
        //? if >=26.1 {
        /*return RenderTypes.textSeeThrough(texture);
        *///?} else {
        return RenderType.textSeeThrough(texture);
        //?}
    }

    //? if <26.1 {
    public record BlendState(boolean enabled, int src, int dst, int srcAlpha, int dstAlpha) implements AutoCloseable {
        @Override
        public void close() {
            GlStateManager._blendFuncSeparate(src, dst, srcAlpha, dstAlpha);
            if (enabled) RenderSystem.enableBlend();
            else RenderSystem.disableBlend();
        }
    }

    public static BlendState captureBlend() {
        return new BlendState(GL11.glIsEnabled(GL11.GL_BLEND),
                GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
                GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
    }
    //?}

    static float smoothingFactor(float rate, float dt) { return (float) (1.0 - Math.exp(-rate * dt)); }

    static float edgeFade(float t, float fade) { return Mth.clamp(Math.min(t, 1 - t) / fade, 0, 1); }

    static float channel(int color, int shift) { return ((color >> shift) & 0xFF) / 255f; }

    private static final int[] BEAM_VERTEX_ORDER = {0, 1, 2, 3, 1, 0, 3, 2};
    private static final int[] RIBBON_VERTEX_ORDER = {0, 3, 2, 1, 1, 2, 3, 0};

    // Corners are ordered by UV: (0,v0), (1,v0), (1,v1), (0,v1).
    static void gradientQuad(PoseStack.Pose pose, VertexConsumer consumer,
            float ax, float ay, float az, float bx, float by, float bz,
            float cx, float cy, float cz, float dx, float dy, float dz,
            float r, float g, float b, float a0, float a1, float v0, float v1,
            float nx, float ny, float nz, boolean ribbon) {
        int vertices = 4;
        //? if >=26.1
        /*vertices = 8;*/
        int[] order = ribbon ? RIBBON_VERTEX_ORDER : BEAM_VERTEX_ORDER;
        for (int i = 0; i < vertices; i++) {
            boolean back = i >= 4;
            int corner = order[i];
            float x = switch (corner) { case 0 -> ax; case 1 -> bx; case 2 -> cx; default -> dx; };
            float y = switch (corner) { case 0 -> ay; case 1 -> by; case 2 -> cy; default -> dy; };
            float z = switch (corner) { case 0 -> az; case 1 -> bz; case 2 -> cz; default -> dz; };
            float sign = back ? -1 : 1;
            VertexEmitter.fullBright(pose, consumer, x, y, z, r, g, b, corner < 2 ? a0 : a1,
                    corner == 1 || corner == 2 ? 1 : 0, corner < 2 ? v0 : v1,
                    nx * sign, ny * sign, nz * sign);
        }
    }

    public static double findSuitableYPosition(BlockGetter level, BlockPos pos, float offsetY, int maxUp, int maxDown) {
        BlockPos belowSource = pos.below();
        BlockState belowSourceState = level.getBlockState(belowSource);
        VoxelShape belowSourceShape = belowSourceState.getCollisionShape(level, belowSource, CollisionContext.empty());
        double sourceSurfaceY = belowSourceShape.isEmpty() ? pos.getY() : belowSource.getY() + belowSourceShape.max(Direction.Axis.Y);

        double bestPosition = sourceSurfaceY + offsetY;
        double biasedTarget = bestPosition + 1.0;
        double bestDistance = Double.POSITIVE_INFINITY;
        double waterPosition = bestPosition;
        double waterTarget = pos.getY() + offsetY;
        double waterDistance = Double.POSITIVE_INFINITY;

        for (int yOffset = -maxDown; yOffset <= maxUp; yOffset++) {
            BlockPos checkPos = pos.offset(0, yOffset, 0);
            BlockState checkState = level.getBlockState(checkPos);
            VoxelShape checkShape = checkState.getCollisionShape(level, checkPos, CollisionContext.empty());

            var fluid = checkState.getFluidState();
            boolean water = checkShape.isEmpty() && fluid.is(FluidTags.WATER);
            boolean solid = !checkShape.isEmpty() || (!checkState.isAir() && PathUtils.isBlockValidPath(checkState));
            if (!water && !solid) continue;

            BlockPos abovePos = checkPos.above();
            BlockState aboveState = level.getBlockState(abovePos);
            if (aboveState.getFluidState().is(FluidTags.WATER)
                    || !aboveState.getCollisionShape(level, abovePos, CollisionContext.empty()).isEmpty()) continue;

            double candidate = Double.NaN;
            if (water) {
                candidate = checkPos.getY() + fluid.getHeight(level, checkPos) + offsetY;
                double distance = Math.abs(candidate - waterTarget);
                if (distance < waterDistance) {
                    waterPosition = candidate;
                    waterDistance = distance;
                }
            }
            if (solid && (aboveState.isAir() || !PathUtils.isBlockValidPath(aboveState))) {
                double surfaceY = checkShape.isEmpty() ? checkPos.getY() + 1.0 : checkPos.getY() + checkShape.max(Direction.Axis.Y);
                double solidY = surfaceY + offsetY;
                if (!water || Math.abs(solidY - biasedTarget) < Math.abs(candidate - biasedTarget)) candidate = solidY;
            }
            double distance = Math.abs(candidate - biasedTarget);
            if (distance < bestDistance) {
                bestPosition = candidate;
                bestDistance = distance;
            }
        }

        BlockState sourceState = level.getBlockState(pos);
        boolean sourceHasCollision = !sourceState.getCollisionShape(level, pos, CollisionContext.empty()).isEmpty();
        boolean onWater = !sourceHasCollision && (
                (belowSourceShape.isEmpty() && belowSourceState.getFluidState().is(FluidTags.WATER))
                        || sourceState.getFluidState().is(FluidTags.WATER));
        return onWater && waterDistance < Double.POSITIVE_INFINITY ? waterPosition : bestPosition;
    }

    public static class ShaderHelper {
        private static final boolean IS_IRIS_LOADED = Platform.INSTANCE.isModLoaded("iris") || Platform.INSTANCE.isModLoaded("oculus");
        public static float shaderAlphaOffset = 0.0f;
        private static Function<ResourceLocation, RenderType> shaderRenderTypeFactory = CustomRenderTypes::beaconBeamNoCull;

        public static boolean areShadersActive() {
            //? if >=26.1 {
            /*return false;
            *///?} else {
            return IS_IRIS_LOADED && IrisInternal.isShaderActive();
            //?}
        }

        public static String getShaderPackName() {
            //? if >=26.1 {
            /*return null;
            *///?} else {
            return IS_IRIS_LOADED ? IrisInternal.getPackName() : null;
            //?}
        }

        private record Preset(String pack, Function<ResourceLocation, RenderType> factory, String label, float offset) {}

        private static final List<Preset> PRESETS = List.of(
                new Preset("Astra", CustomRenderTypes::eyesNoCull, "eyesNoCull", -0.80f),
                new Preset("Bliss", CustomRenderTypes::eyesNoCull, "eyesNoCull", -0.60f),
                new Preset("BSL", CustomRenderTypes::eyesNoCull, "eyesNoCull", -0.55f),
                new Preset("ComplementaryUnbound", RenderUtil::translucentEmissive, "entityTranslucentEmissive", -0.50f),
                new Preset("FastPBR", CustomRenderTypes::eyesNoCull, "entityTranslucentEmissive", -0.50f),
                new Preset("Hysteria", RenderUtil::textSeeThrough, "textSeeThrough", 0f),
                new Preset("Insanity", CustomRenderTypes::eyesNoCull, "eyesNoCull", -0.85f),
                new Preset("Kappa", CustomRenderTypes::eyesNoCull, "entityTranslucentEmissive", 0f),
                new Preset("Lux", CustomRenderTypes::beaconBeamNoCull, "beaconBeamNoCull", -0.70f),
                new Preset("MakeUp", CustomRenderTypes::beaconBeamNoCull, "beaconBeamNoCull", -0.50f),
                new Preset("miniature", CustomRenderTypes::beaconBeamNoCull, "beaconBeamNoCull", -0.50f),
                new Preset("Nostalgia", CustomRenderTypes::eyesNoCull, "eyesNoCull", -0.50f),
                new Preset("Pastel", CustomRenderTypes::beaconBeamNoCull, "beaconBeamNoCull", -0.50f),
                new Preset("photon", CustomRenderTypes::particleTranslucentNoCull, "particleTranslucentNoCull", 0f),
                new Preset("rethinking-voxels", RenderUtil::translucentEmissive, "entityTranslucentEmissive", 0f),
                new Preset("Solas", RenderUtil::translucentEmissive, "entityTranslucentEmissive", -0.50f),
                new Preset("superDuperVanilla", CustomRenderTypes::eyesNoCull, "eyesNoCull", -0.95f));
        private static final Preset DEFAULT = new Preset("", CustomRenderTypes::beaconBeamNoCull, "beaconBeamNoCull", 0f);

        public static void configureForActiveShader(String packName) {
            String normalizedPack = (packName == null || packName.isBlank()) ? "NONE" : packName;
            Preset preset = DEFAULT;
            if (packName != null && !packName.isBlank()) {
                for (Preset candidate : PRESETS) {
                    if (packName.contains(candidate.pack())) {
                        preset = candidate;
                        break;
                    }
                }
            }
            shaderAlphaOffset = preset.offset();
            shaderRenderTypeFactory = preset.factory();
            ViaRomana.log(2, "Shader preset applied for '{}': renderType='{}', alphaOffset='{}'", normalizedPack, preset.label(), shaderAlphaOffset);
        }

        public static RenderType getShaderSpecificType(ResourceLocation texture) {
            return shaderRenderTypeFactory.apply(texture);
        }

        //? if <26.1 {
        private static class IrisInternal {
            private static final java.lang.reflect.Method CURRENT_PACK_NAME = findCurrentPackNameMethod();

            private static java.lang.reflect.Method findCurrentPackNameMethod() {
                try {
                    return net.irisshaders.iris.Iris.class.getMethod("getCurrentPackName");
                } catch (Throwable ignored) {
                    return null;
                }
            }

            static boolean isShaderActive() {
                try {
                    return net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse();
                } catch (Throwable t) { return false; }
            }

            static String getPackName() {
                try {
                    if (CURRENT_PACK_NAME != null) return (String) CURRENT_PACK_NAME.invoke(null);

                    Object obj = net.irisshaders.iris.Iris.getIrisConfig().getShaderPackName();
                    if (obj instanceof Optional<?> opt) return (String) opt.orElse(null);
                    return (String) obj;
                } catch (Throwable t) { return null; }
            }
        }
        //?}
    }

    //? if >=26.1 {
    /*public static final class CustomRenderTypes {
        public static RenderType beaconBeamNoCull(ResourceLocation texture) { return RenderTypes.beaconBeam(texture, true); }

        public static RenderType eyesNoCull(ResourceLocation texture) { return RenderTypes.eyes(texture); }

        public static RenderType particleTranslucentNoCull(ResourceLocation texture) {
            return RenderTypes.entityTranslucent(texture);
        }
    }
    *///?} else {
    public static abstract class CustomRenderTypes extends RenderType {
        private static final Map<ResourceLocation, RenderType> BEACON_BEAM_CACHE = new HashMap<>();
        private static final Map<ResourceLocation, RenderType> EYES_CACHE = new HashMap<>();
        private static final Map<ResourceLocation, RenderType> PARTICLE_TRANSLUCENT_CACHE = new HashMap<>();
        private static final ShaderStateShard PARTICLE_SHADER_STATE = new ShaderStateShard(GameRenderer::getParticleShader);

        private CustomRenderTypes(String s, VertexFormat v, VertexFormat.Mode m, int i, boolean b, boolean b2, Runnable r, Runnable r2) {
            super(s, v, m, i, b, b2, r, r2);
        }

        private static RenderType createNoCull(String name, ResourceLocation texture, VertexFormat format,
                ShaderStateShard shader, TransparencyStateShard transparency, WriteMaskStateShard writeMask,
                boolean lightmap) {
            var state = CompositeState.builder()
                    .setShaderState(shader)
                    .setTextureState(new TextureStateShard.TextureStateShard(texture, false, false))
                    .setTransparencyState(transparency)
                    .setCullState(NO_CULL)
                    .setWriteMaskState(writeMask);
            if (lightmap) state.setLightmapState(LIGHTMAP);
            return create(name, format, VertexFormat.Mode.QUADS, 1536, false, true, state.createCompositeState(false));
        }

        public static RenderType beaconBeamNoCull(ResourceLocation texture) {
            return BEACON_BEAM_CACHE.computeIfAbsent(texture, t -> createNoCull("beacon_beam_no_cull", t,
                    DefaultVertexFormat.BLOCK, RENDERTYPE_BEACON_BEAM_SHADER, TRANSLUCENT_TRANSPARENCY, COLOR_WRITE, false));
        }

        public static RenderType eyesNoCull(ResourceLocation texture) {
            return EYES_CACHE.computeIfAbsent(texture, t -> createNoCull("eyes_no_cull", t,
                    DefaultVertexFormat.NEW_ENTITY, RENDERTYPE_EYES_SHADER, ADDITIVE_TRANSPARENCY, COLOR_WRITE, false));
        }

        public static RenderType particleTranslucentNoCull(ResourceLocation texture) {
            return PARTICLE_TRANSLUCENT_CACHE.computeIfAbsent(texture, t -> createNoCull("particle_translucent_no_cull", t,
                    DefaultVertexFormat.PARTICLE, PARTICLE_SHADER_STATE, ADDITIVE_TRANSPARENCY, COLOR_DEPTH_WRITE, true));
        }
    }
    //?}
}
