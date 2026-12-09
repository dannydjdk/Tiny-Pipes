package com.dannyandson.tinypipes.blocks.rendering;

import com.dannyandson.tinypipes.Config;
import com.dannyandson.tinypipes.TinyPipes;
import com.dannyandson.tinypipes.blocks.PipeBlockEntity;
import com.dannyandson.tinypipes.blocks.PipeConnectionState;
import com.dannyandson.tinypipes.components.RenderHelper;
import com.dannyandson.tinypipes.components.full.AbstractCapFullPipe;
import com.dannyandson.tinypipes.components.full.AbstractCenterCablePipe;
import com.dannyandson.tinypipes.components.full.AbstractFullPipe;
import com.dannyandson.tinypipes.components.full.PrettyPipesCablePipe;
import com.dannyandson.tinypipes.components.full.RedstonePipe;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

public class PipeBlockEntityRenderer implements BlockEntityRenderer<PipeBlockEntity> {

    public PipeBlockEntityRenderer(BlockEntityRendererProvider.Context context){
    }

    @Override
    public void render(PipeBlockEntity pipeBlockEntity, float partialTick, PoseStack poseStack, MultiBufferSource buffer, int combinedLight, int combinedOverlay) {
        CachedPipeRenderer cache = pipeBlockEntity.getCachedRenderer();

        // Check if we need to rebuild the cache
        if (cache.isDirty() || cache.lightChanged(combinedLight)) {
            cache.rebuild(
                    (capturePoseStack, captureBuffer) ->
                            renderGeometry(pipeBlockEntity, capturePoseStack, captureBuffer, combinedLight, combinedOverlay),
                    combinedLight
            );
        }

        // Replay cached vertices with the real PoseStack (applies block-to-world transform)
        cache.replay(poseStack, buffer, combinedLight);

        // Pretty Pipes items move every frame, so they're drawn outside the vertex cache.
        if (TinyPipes.PP_LOADED
                && pipeBlockEntity.getCamouflageBlockState() == null
                && pipeBlockEntity.getPipe(AbstractCenterCablePipe.SLOT) instanceof PrettyPipesCablePipe) {
            com.dannyandson.tinypipes.setup.PrettyPipesIntegration.renderItems(pipeBlockEntity, partialTick, poseStack, buffer, combinedLight, combinedOverlay);
        }
    }

    /**
     * The actual geometry generation logic.
     * Called during cache rebuild with a capture PoseStack (identity) and capture buffer.
     * Positions are baked into block-local space during capture; on replay only the
     * block-to-world transform from the real PoseStack is applied.
     */
    public static void renderGeometry(PipeBlockEntity pipeBlockEntity, PoseStack poseStack, MultiBufferSource buffer, int combinedLight, int combinedOverlay) {
        renderGeometry(pipeBlockEntity, poseStack, buffer, combinedLight, combinedOverlay, 1.0f);
    }

    public static void renderGeometry(PipeBlockEntity pipeBlockEntity, PoseStack poseStack, MultiBufferSource buffer, int combinedLight, int combinedOverlay, float alpha) {
        RenderType renderType = alpha < 1.0f ? RenderType.translucent() : RenderType.solid();
        VertexConsumer builder = buffer.getBuffer(renderType);

        if(pipeBlockEntity.getCamouflageBlockState()!=null) {
            BlockState camouflageState = pipeBlockEntity.getCamouflageBlockState();
            var blockRenderer = Minecraft.getInstance().getBlockRenderer();
            BakedModel model = blockRenderer.getBlockModel(camouflageState);

            poseStack.pushPose();
            blockRenderer.getModelRenderer().tesselateBlock(
                    pipeBlockEntity.getLevel(),
                    model,
                    camouflageState,
                    pipeBlockEntity.getBlockPos(),
                    poseStack,
                    builder,
                    false,
                    RandomSource.create(),
                    camouflageState.getSeed(pipeBlockEntity.getBlockPos()),
                    combinedOverlay
            );
            poseStack.popPose();

            return;
        }

        TextureAtlasSprite sprite = pipeBlockEntity.getCenterSprite();
        AbstractFullPipe[] pipes = pipeBlockEntity.getPipes();
        boolean single = pipes.length == 1;

        poseStack.pushPose();

        //draw center cube (a lone Pretty Pipes cable is an open frame, so items stay visible inside)
        if (single && pipes[0] instanceof PrettyPipesCablePipe) {
            // no center cube
        } else if (single)
            RenderHelper.drawCube(poseStack, builder, sprite, 0.4f, 0.6f, 0.4f, 0.6f, 0.4f, 0.6f, combinedLight, 0xFFFFFFFF, alpha);
        else
            RenderHelper.drawCube(poseStack, builder, sprite, 0.3125f, 0.6875f, 0.3125f, 0.6875f, 0.3125f, 0.6875f, combinedLight, 0xFFFFFFFF, alpha);

        for (AbstractFullPipe pipe : pipes) {
            RedstonePipe rsPipe = (pipe instanceof RedstonePipe)?(RedstonePipe) pipe:null;
            AbstractCapFullPipe<?> capPipe = (pipe instanceof AbstractCapFullPipe)?(AbstractCapFullPipe<?>) pipe:null;
            int color = pipe.getColor();
            int upgrades = (pipe instanceof AbstractCapFullPipe)?((AbstractCapFullPipe<?>) pipe).getSpeedUpgradeCount():0;
            // fallback channel band for any pipe type that doesn't expose per-side channels
            Integer channelColor = 0xFF222222;
            int[] chevronColors = computeChevronColors(upgrades);
            poseStack.pushPose();

            // Center cables render through the center core, not a 2x2 quadrant slot.
            if (pipe instanceof AbstractCenterCablePipe cable) {
                if (cable instanceof PrettyPipesCablePipe ppCable)
                    drawPrettyPipesCable(poseStack, builder, ppCable, pipes, !single, combinedLight, alpha);
                else
                    drawCenterCable(poseStack, builder, cable, !single, combinedLight, alpha);
                poseStack.popPose();
                continue;
            }

            int slot = (single)?-1: pipe.slotPos();
            sprite = pipe.getSprite();
            for (Direction direction : new Direction[]{Direction.NORTH, Direction.WEST, Direction.SOUTH, Direction.EAST}) {
                Integer connectionColor = connectionColorFor(rsPipe, capPipe, pipe, channelColor, direction);
                drawSide(pipe.getPipeSideStatus(direction), slot, poseStack, builder, sprite, combinedLight,direction.getAxisDirection(), color, connectionColor, pipe.getNeighborIsPipeCluster(direction), chevronColors, alpha);
                poseStack.translate(0, 0, 1);
                poseStack.mulPose(Axis.YP.rotationDegrees(90));
            }

            Integer connectionColor = connectionColorFor(rsPipe, capPipe, pipe, channelColor, Direction.UP);
            poseStack.mulPose(Axis.XP.rotationDegrees(90));
            poseStack.translate(0, 0, -1);
            drawSide(pipe.getPipeSideStatus(Direction.UP), slot, poseStack, builder, sprite, combinedLight, Direction.AxisDirection.POSITIVE,color, connectionColor, pipe.getNeighborIsPipeCluster(Direction.UP), chevronColors, alpha);

            connectionColor = connectionColorFor(rsPipe, capPipe, pipe, channelColor, Direction.DOWN);
            poseStack.mulPose(Axis.YP.rotationDegrees(180));
            poseStack.translate(-1, 0, -1);
            drawSide(pipe.getPipeSideStatus(Direction.DOWN), slot , poseStack, builder, sprite, combinedLight, Direction.AxisDirection.NEGATIVE,color, connectionColor, pipe.getNeighborIsPipeCluster(Direction.DOWN), chevronColors, alpha);

            poseStack.popPose();
        }

        poseStack.popPose();
    }

    /**
     * Resolves the channel band color for a side. Redstone and cap pipes expose per-side
     * channels via getColor(Direction); any other pipe type falls back to a plain band on
     * sides facing a non-pipe neighbor (null = no band on pipe-to-pipe sides).
     */
    private static Integer connectionColorFor(RedstonePipe rsPipe, AbstractCapFullPipe<?> capPipe, AbstractFullPipe pipe, int channelColor, Direction direction) {
        if (rsPipe != null) return rsPipe.getColor(direction);
        if (capPipe != null) return capPipe.getColor(direction);
        return (!pipe.getNeighborHasSamePipeType(direction)) ? channelColor : null;
    }

    private static void drawSide(PipeConnectionState sideStatus, int slot, PoseStack poseStack, VertexConsumer builder, TextureAtlasSprite sprite, int combinedLight, Direction.AxisDirection dir, int pipeColor, Integer connectionColor, Boolean clusterNeighbor, int[] chevronColors, float alpha) {
        // 0.359375f 0.5f 0.640625f
        boolean alt = dir == Direction.AxisDirection.NEGATIVE;
        boolean xRight = (slot == 0 && alt) || (slot == 1 && !alt) || (slot == 2 && alt) || (slot == 3 && !alt);
        boolean yUpper = slot == 0 || slot == 1;

        float xmin = slot == -1 ? 0.4296875f : xRight ? 0.5f : 0.359375f;
        float xmax = slot == -1 ? 0.5703125f : xRight ? 0.640625f : 0.5f;
        float zmin = slot == -1 ? 0.4296875f : yUpper ? 0.5f : 0.359375f;
        float zmax = slot == -1 ? 0.5703125f : yUpper ? 0.640625f : 0.5f;
        float ymax = slot == -1 ? 0.4296875f : 0.3125f;

        if (sideStatus == PipeConnectionState.ENABLED) {
            if (slot==-1 && clusterNeighbor!=null && clusterNeighbor){
                RenderHelper.drawCube(poseStack, builder, sprite, xmin, xmax, 0.0625f, ymax, zmin, zmax, combinedLight, pipeColor, alpha);
                RenderHelper.drawCube(poseStack, builder, sprite, 0.359375f, 0.640625f, 0, 0.0625f, 0.359375f, 0.640625f, combinedLight, pipeColor, alpha);
            }else if (connectionColor==null) {
                RenderHelper.drawCube(poseStack, builder, sprite, xmin, xmax, 0, ymax, zmin, zmax, combinedLight, pipeColor, alpha);
            }else{
                RenderHelper.drawCube(poseStack, builder, sprite, xmin, xmax, 0, ymax, zmin, zmax, combinedLight, pipeColor, alpha);
                RenderHelper.drawCube(poseStack, builder, PipeBlockEntity.getWhitePipeSprite(), xmin-.005f, xmax+.005f, 0.0625f, 0.125f, zmin-.005f, zmax+.005f, combinedLight, connectionColor, alpha);
            }
            // Speed-upgrade chevrons point outward (in the output flow direction).
            if (connectionColor != null && chevronColors.length > 0)
                drawChevrons(poseStack, builder, combinedLight, slot, xmin, xmax, zmin, zmax, ymax, chevronColors, true, alpha);
        } else if (sideStatus == PipeConnectionState.PULLING) {
            RenderHelper.drawCube(poseStack, builder, sprite, xmin, xmax, 0.125f, ymax, zmin, zmax, combinedLight, pipeColor, alpha);
            RenderHelper.drawCube(poseStack, builder, PipeBlockEntity.getPullSprite(), xmin, xmax, 0, 0.125f, zmin, zmax, combinedLight, (connectionColor==null)?0xFFFFFFFF:connectionColor, alpha);
            // Speed-upgrade chevrons point inward (in the pull flow direction).
            if (connectionColor != null && chevronColors.length > 0)
                drawChevrons(poseStack, builder, combinedLight, slot, xmin, xmax, zmin, zmax, ymax, chevronColors, false, alpha);
        } else if (slot != -1) {
            RenderHelper.drawCube(poseStack, builder, sprite, xmin, xmax, 0.28125f, 0.3125f, zmin, zmax, combinedLight, pipeColor, alpha);
        }

    }

    // --- Speed-upgrade chevrons -------------------------------------------------------------
    // Speed upgrades are shown as chevron tiles along the active (business-end) arms:
    // up to CHEVRON_TIER_SIZE chevrons are displayed, and each completed tier of that many upgrades
    // advances the chevron color.

    private static final int CHEVRON_TIER_SIZE = 3;            // chevrons shown per color tier
    private static final int CHEVRON_COLOR_START = 0xFF29555E;
    private static final int CHEVRON_COLOR_END   = 0xFF4444FF;
    private static final float CHEVRON_COLOR_BIAS = 1.7f;      // >1 leans mid-tiers toward the start color
    private static final int[] NO_CHEVRONS = new int[0];

    /**
     * Draws the chevron tiles for one arm just inside the cap/band zone.
     * When outward is true the chevrons are flipped to point toward the tip (output
     * flow); otherwise they point toward the center (pull flow).
     */
    private static void drawChevrons(PoseStack poseStack, VertexConsumer builder, int combinedLight,
                                     int slot, float xmin, float xmax, float zmin, float zmax, float ymax,
                                     int[] colors, boolean outward, float alpha) {
        TextureAtlasSprite chevron = PipeBlockEntity.getChevronSprite();
        boolean bundle = slot != -1;
        float len   = bundle ? 0.042f : 0.05f;    // length of one chevron tile along the arm
        float start = 0.125f;                      // butted against the cap/band, near the tip
        float raise = 0.004f;                      // sit just above the arm surface

        int n = colors.length;
        for (int i = 0; i < n; i++) {
            float y0 = start + i * (len);
            float y1 = y0 + len;
            if (y1 > ymax - 0.005f) break;         // ran out of arm (shouldn't happen at <= 3 tiles)

            // The current-tier (newest) color fills from the outer end (tip) inward
            int color = colors[i];

            poseStack.pushPose();
            if (outward) {
                // Flip end-for-end along the arm so the chevron points toward the tip.
                float pcX = 1f - (xmin + xmax) / 2f;
                float pcZ = (y0 + y1) / 2f;
                poseStack.translate(pcX, 0.5f, pcZ);
                poseStack.mulPose(Axis.YP.rotationDegrees(180));
                poseStack.translate(-pcX, -0.5f, -pcZ);
            }
            RenderHelper.drawCube(poseStack, builder, chevron,
                    xmin - raise, xmax + raise, y0, y1, zmin - raise, zmax + raise,
                    combinedLight, color, alpha, false);
            poseStack.popPose();
        }
    }

    /**
     * Maps a speed-upgrade count to the chevron colors to display (leading-first). The number of
     * color tiers is derived from the configured maximum, so the full color range always spans the
     * configured start/end colors regardless of the cap.
     */
    private static int[] computeChevronColors(int upgrades) {
        if (upgrades <= 0) return NO_CHEVRONS;
        int max = Math.max(Config.SPEED_UPGRADE_MAX.get(), upgrades);
        int numTiers = (max + CHEVRON_TIER_SIZE - 1) / CHEVRON_TIER_SIZE;
        int tier = (upgrades - 1) / CHEVRON_TIER_SIZE;
        int within = upgrades - tier * CHEVRON_TIER_SIZE;          // 1..CHEVRON_TIER_SIZE
        int curColor = tierColor(tier, numTiers);
        if (tier == 0) {
            int[] out = new int[within];
            for (int i = 0; i < within; i++) out[i] = curColor;
            return out;
        }
        int prevColor = tierColor(tier - 1, numTiers);
        int[] out = new int[CHEVRON_TIER_SIZE];
        for (int i = 0; i < CHEVRON_TIER_SIZE; i++)
            out[i] = (i < within) ? curColor : prevColor;          // leading current tier, then previous
        return out;
    }

    /**
     * Interpolates between CHEVRON_COLOR_START and CHEVRON_COLOR_END (per RGB channel) for the
     * given tier, so the full color range spans the two endpoints regardless of the configured cap.
     */
    private static int tierColor(int tier, int numTiers) {
        float t = (numTiers <= 1) ? 0f : (float) tier / (numTiers - 1);
        t = (float) Math.pow(t, CHEVRON_COLOR_BIAS);   // bias mid tiers toward the start color
        int sr = (CHEVRON_COLOR_START >> 16) & 0xFF, sg = (CHEVRON_COLOR_START >> 8) & 0xFF, sb = CHEVRON_COLOR_START & 0xFF;
        int er = (CHEVRON_COLOR_END   >> 16) & 0xFF, eg = (CHEVRON_COLOR_END   >> 8) & 0xFF, eb = CHEVRON_COLOR_END   & 0xFF;
        int r = Math.round(sr + (er - sr) * t);
        int g = Math.round(sg + (eg - sg) * t);
        int b = Math.round(sb + (eb - sb) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * Draws a solid center cable (e.g. Refined Storage) through the center core of the block: a small
     * central cube plus a thin nub toward each connected side; in a bundle, unconnected sides get a short
     * stub standing proud of the quadrant stubs so the cable is visible. Connection state is computed
     * server-side by the cable's integration and read here for rendering. Uses the white pipe sprite
     * tinted with the cable color, so no dedicated texture is required for the in-world cable.
     * Drawn in block-local 0..1 coordinates, matching the center-cube convention.
     */
    private static void drawCenterCable(PoseStack poseStack, VertexConsumer builder, AbstractCenterCablePipe cable, boolean bundle, int combinedLight, float alpha) {
        TextureAtlasSprite white = PipeBlockEntity.getWhitePipeSprite();
        int color = cable.getColor();
        float lo = cable.coreMin(), hi = cable.coreMax();
        float s = cable.stubDepth(), c = AbstractCenterCablePipe.BUNDLE_CUBE_DEPTH;

        // center core
        RenderHelper.drawCube(poseStack, builder, white, lo, hi, lo, hi, lo, hi, combinedLight, color, alpha);

        // Thin nub from the core out to the face for each connected side.
        // drawCube's parameters are NOT world-aligned: its x-param maps to (1 - worldX), its y-param
        // maps to world Z (depth), and its z-param maps to world Y (height). Map each world Direction
        // onto the correct drawCube parameter accordingly.
        for (Direction d : Direction.values()) {
            float x0 = lo, x1 = hi, y0 = lo, y1 = hi, z0 = lo, z1 = hi;
            if (!cable.isConnected(d)) {
                if (!bundle) continue;
                // Stub from depth s to the bundle center cube surface (same parameter mapping as below).
                switch (d) {
                    case EAST  -> { x0 = s; x1 = c; }
                    case WEST  -> { x0 = 1f - c; x1 = 1f - s; }
                    case UP    -> { z0 = 1f - c; z1 = 1f - s; }
                    case DOWN  -> { z0 = s; z1 = c; }
                    case SOUTH -> { y0 = 1f - c; y1 = 1f - s; }
                    case NORTH -> { y0 = s; y1 = c; }
                }
                RenderHelper.drawCube(poseStack, builder, white, x0, x1, y0, y1, z0, z1, combinedLight, color, alpha);
                continue;
            }
            switch (d) {
                case EAST  -> { x0 = 0f; x1 = lo; }   // world +X (x-param is flipped)
                case WEST  -> { x0 = hi; x1 = 1f; }   // world -X
                case UP    -> { z0 = hi; z1 = 1f; }   // world +Y (z-param is height)
                case DOWN  -> { z0 = 0f; z1 = lo; }   // world -Y
                case SOUTH -> { y0 = hi; y1 = 1f; }   // world +Z (y-param is depth)
                case NORTH -> { y0 = 0f; y1 = lo; }   // world -Z
            }
            RenderHelper.drawCube(poseStack, builder, white, x0, x1, y0, y1, z0, z1, combinedLight, color, alpha);
        }
    }

    /**
     * Draws the Pretty Pipes cable as a thin open frame like a Pretty Pipes pipe but shaped like other Tiny Pipes.
     */
    private static void drawPrettyPipesCable(PoseStack poseStack, VertexConsumer builder, PrettyPipesCablePipe cable, AbstractFullPipe[] pipes, boolean bundle, int combinedLight, float alpha) {
        TextureAtlasSprite white = PipeBlockEntity.getWhitePipeSprite();
        int color = cable.getColor();
        float a = cable.coreMin(), b = cable.coreMax(), t = PrettyPipesCablePipe.BAR;
        float[][] corners = {{a, a + t}, {b - t, b}};
        // Where connected rails end: the center cube's faces, or the core (hidden in the bundle cube).
        float c0 = bundle ? a : PrettyPipesCablePipe.CUBE_MIN, c1 = bundle ? b : PrettyPipesCablePipe.CUBE_MAX;
        float ct = PrettyPipesCablePipe.CUBE_BAR;

        if (!bundle) {
            float[][] cubeCorners = {{c0, c0 + ct}, {c1 - ct, c1}};
            for (float[] k1 : cubeCorners) {
                for (float[] k2 : cubeCorners) {
                    worldBox(poseStack, builder, white, k1[0], k1[1], c0, c1, k2[0], k2[1], combinedLight, color, alpha);
                    worldBox(poseStack, builder, white, c0 + ct, c1 - ct, k1[0], k1[1], k2[0], k2[1], combinedLight, color, alpha);
                    worldBox(poseStack, builder, white, k1[0], k1[1], k2[0], k2[1], c0 + ct, c1 - ct, combinedLight, color, alpha);
                }
            }
        }

        float depth = cable.stubDepth(), cube = AbstractCenterCablePipe.BUNDLE_CUBE_DEPTH;
        for (Direction d : Direction.values()) {
            boolean positive = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            float s0, s1;
            if (cable.isConnected(d)) {
                // Rails from the face (or the connector plate) to the center cube or core.
                s0 = positive ? c1 : 0f;
                s1 = positive ? 1f : c0;
                if (!bundle) {
                    // The cable's bars continue across the cube face so the rails meet the cube's edges.
                    drawCrossBars(poseStack, builder, white, d, positive ? c1 - ct : c0, positive ? c1 : c0 + ct,
                            c0 + ct, c1 - ct, a, b, t, combinedLight, color, alpha);
                }
                if (cable.facesPipe(d) && !quadrantConnects(pipes, d)) {
                    float p = PrettyPipesCablePipe.PLATE_DEPTH;
                    drawPlate(poseStack, builder, white, d, positive ? 1f - p : 0f, positive ? 1f : p, a, b, t, combinedLight, color, alpha);
                    if (positive) s1 = 1f - p;
                    else s0 = p;
                }
            } else if (bundle) {
                // Short rails from the stub depth to the bundle center cube surface, with a square at the outer end.
                s0 = positive ? 1f - cube : depth;
                s1 = positive ? 1f - depth : cube;
                float r0 = positive ? s1 - t : s0, r1 = positive ? s1 : s0 + t;
                drawRing(poseStack, builder, white, d, r0, r1, a, b, t, combinedLight, color, alpha);
                // Rails stop where the square starts so no faces overlap.
                if (positive) s1 = r0;
                else s0 = r1;
            } else continue;
            for (float[] k1 : corners)
                for (float[] k2 : corners)
                    plateBox(poseStack, builder, white, d, s0, s1, k1[0], k1[1], k2[0], k2[1], combinedLight, color, alpha);
        }
    }

    // A quadrant pipe's arm on this side would share faces with the connector plate, so the plate is skipped there.
    private static boolean quadrantConnects(AbstractFullPipe[] pipes, Direction d) {
        for (AbstractFullPipe pipe : pipes)
            if (!(pipe instanceof AbstractCenterCablePipe) && pipe.getPipeSideStatus(d) != PipeConnectionState.DISABLED)
                return true;
        return false;
    }

    /**
     * Connector plate in the depth range [d0, d1] along d's axis: a square ring the size of a PP pipe arm, so the
     * neighbor's rails meet its corners, plus the cable's frame bars (at [a, a+t] and [b-t, b]) continued across
     * the ring so the cable's frame visibly joins it.
     */
    private static void drawPlate(PoseStack poseStack, VertexConsumer builder, TextureAtlasSprite sprite, Direction d,
                                  float d0, float d1, float a, float b, float t, int combinedLight, int color, float alpha) {
        float o0 = PrettyPipesCablePipe.PLATE_MIN, o1 = PrettyPipesCablePipe.PLATE_MAX, w = PrettyPipesCablePipe.PLATE_BAR;
        drawRing(poseStack, builder, sprite, d, d0, d1, o0, o1, w, combinedLight, color, alpha);
        drawCrossBars(poseStack, builder, sprite, d, d0, d1, o0 + w, o1 - w, a, b, t, combinedLight, color, alpha);
    }

    // Square ring [o0, o1] with bars of width w: two full-length bars along u, two shorter bars along v between them.
    private static void drawRing(PoseStack poseStack, VertexConsumer builder, TextureAtlasSprite sprite, Direction d,
                                 float d0, float d1, float o0, float o1, float w, int combinedLight, int color, float alpha) {
        plateBox(poseStack, builder, sprite, d, d0, d1, o0, o0 + w, o0, o1, combinedLight, color, alpha);
        plateBox(poseStack, builder, sprite, d, d0, d1, o1 - w, o1, o0, o1, combinedLight, color, alpha);
        plateBox(poseStack, builder, sprite, d, d0, d1, o0 + w, o1 - w, o0, o0 + w, combinedLight, color, alpha);
        plateBox(poseStack, builder, sprite, d, d0, d1, o0 + w, o1 - w, o1 - w, o1, combinedLight, color, alpha);
    }

    // The cable's bars ([a, a+t] and [b-t, b]) spanning the inside [i0, i1] of a ring: two full spans along u,
    // and two along v split around them.
    private static void drawCrossBars(PoseStack poseStack, VertexConsumer builder, TextureAtlasSprite sprite, Direction d,
                                      float d0, float d1, float i0, float i1, float a, float b, float t,
                                      int combinedLight, int color, float alpha) {
        float[][] bars = {{a, a + t}, {b - t, b}};
        for (float[] bar : bars) {
            plateBox(poseStack, builder, sprite, d, d0, d1, i0, i1, bar[0], bar[1], combinedLight, color, alpha);
            plateBox(poseStack, builder, sprite, d, d0, d1, bar[0], bar[1], i0, a, combinedLight, color, alpha);
            plateBox(poseStack, builder, sprite, d, d0, d1, bar[0], bar[1], a + t, b - t, combinedLight, color, alpha);
            plateBox(poseStack, builder, sprite, d, d0, d1, bar[0], bar[1], b, i1, combinedLight, color, alpha);
        }
    }

    // Box with [d0, d1] along d's axis and [u0, u1] x [v0, v1] across it (u/v are the other two axes in x, y, z order).
    private static void plateBox(PoseStack poseStack, VertexConsumer builder, TextureAtlasSprite sprite, Direction d,
                                 float d0, float d1, float u0, float u1, float v0, float v1,
                                 int combinedLight, int color, float alpha) {
        switch (d.getAxis()) {
            case X -> worldBox(poseStack, builder, sprite, d0, d1, u0, u1, v0, v1, combinedLight, color, alpha);
            case Y -> worldBox(poseStack, builder, sprite, u0, u1, d0, d1, v0, v1, combinedLight, color, alpha);
            case Z -> worldBox(poseStack, builder, sprite, u0, u1, v0, v1, d0, d1, combinedLight, color, alpha);
        }
    }

    // drawCube with world-aligned bounds; its x-param is (1 - worldX), y-param is world Z and z-param is world Y.
    private static void worldBox(PoseStack poseStack, VertexConsumer builder, TextureAtlasSprite sprite,
                                 float minX, float maxX, float minY, float maxY, float minZ, float maxZ,
                                 int combinedLight, int color, float alpha) {
        RenderHelper.drawCube(poseStack, builder, sprite, 1f - maxX, 1f - minX, minZ, maxZ, minY, maxY, combinedLight, color, alpha);
    }

}
