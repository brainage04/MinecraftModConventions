package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaternionf;

/**
 * R9: draws the model of every ridden entity and every rider into nothing and finds the vertex deepest under the ground
 * below it. The hitbox can't show this, because a renderer may bend or tilt the model.
 */
final class RiddenModelCheck implements SubmitNodeCollector, VertexConsumer {
    private static final double DEEPEST_ALLOWED = 1.0D / 16.0D;
    // A higher block top is a wall beside the entity, not the ground it sank into.
    private static final double DEEPEST_ORIGIN = 0.5D;
    private static final int FULL_LIGHT = 0xF000F0;
    private static final int NO_OVERLAY = 0;
    private static final int WHITE = -1;

    private static Set<String> partsInGround = Set.of();
    private static double stageDepth;
    private static String stageDeepest;

    private final CameraRenderState camera = new CameraRenderState();
    private final BlockPos.MutableBlockPos block = new BlockPos.MutableBlockPos();
    private BlockGetter level;
    private Vec3 origin = Vec3.ZERO;
    private double deepest;

    /** Keeps the deepest point of any ridden model in the open stage. */
    static void measure(Minecraft client) {
        RiddenModelCheck check = null;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!entity.isVehicle() && !entity.isPassenger() || entity.isInvisible()) {
                continue;
            }
            check = check == null ? new RiddenModelCheck() : check;
            double depth = check.depthOf(client.getEntityRenderDispatcher(), entity);
            if (depth > stageDepth) {
                stageDepth = depth;
                stageDeepest = String.format(Locale.ROOT, "the model of the %s %s goes %.2f blocks into the ground"
                        + " at (%.2f, %.2f, %.2f)", entity.isVehicle() ? "ridden" : "riding",
                        entity.getType().toShortString(), depth, entity.getX(),
                        entity.getY(), entity.getZ());
            }
        }
    }

    /** The named model parts may touch the ground for the rest of the take. Everything else still counts. */
    static void allowPartsInGround(Set<String> names) {
        partsInGround = Set.copyOf(names);
    }

    static String stageFault() {
        return stageDepth > DEEPEST_ALLOWED ? stageDeepest : null;
    }

    static void beginStage() {
        stageDepth = 0.0D;
        stageDeepest = null;
    }

    private double depthOf(EntityRenderDispatcher dispatcher, Entity entity) {
        begin(entity.level(), entity.position());
        EntityRenderState state = dispatcher.extractEntity(entity, 1.0F);
        dispatcher.submit(state, camera, 0.0D, 0.0D, 0.0D, new PoseStack(), this);
        return deepest;
    }

    void begin(BlockGetter blocks, Vec3 entityPosition) {
        level = blocks;
        origin = entityPosition;
        deepest = 0.0D;
    }

    double deepest() {
        return deepest;
    }

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        double worldX = origin.x + x;
        double worldY = origin.y + y;
        double worldZ = origin.z + z;
        block.set(worldX, worldY, worldZ);
        VoxelShape shape = level.getBlockState(block).getCollisionShape(level, block);
        if (!shape.isEmpty()) {
            for (AABB box : shape.toAabbs()) {
                double top = block.getY() + box.maxY;
                boolean isGround = top < origin.y + DEEPEST_ORIGIN;
                if (isGround && box.contains(worldX - block.getX(), worldY - block.getY(), worldZ - block.getZ())) {
                    deepest = Math.max(deepest, top - worldY);
                }
            }
        }
        return this;
    }

    @Override
    public <S> void submitModel(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType,
            int lightCoords, int overlayCoords, int tintedColor, UvMapping uvMapping, int outlineColor) {
        model.setupAnim(state);
        Function<String, ModelPart> parts = model.root().createPartLookup();
        List<ModelPart> hidden = partsInGround.stream().map(parts).filter(part -> part != null && part.visible).toList();
        hidden.forEach(part -> part.visible = false);
        try {
            model.renderToBuffer(poseStack, this, FULL_LIGHT, NO_OVERLAY, WHITE);
        } finally {
            hidden.forEach(part -> part.visible = true);
        }
    }

    @Override
    public void submitCustomGeometry(PoseStack poseStack, RenderType renderType, CustomGeometryRenderer renderer) {
        renderer.render(poseStack.last(), this);
    }

    @Override
    public OrderedSubmitNodeCollector order(int order) {
        return this;
    }

    @Override
    public VertexConsumer setColor(int r, int g, int b, int a) {
        return this;
    }

    @Override
    public VertexConsumer setColor(int color) {
        return this;
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        return this;
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        return this;
    }

    @Override
    public VertexConsumer setUv3(float u, float v) {
        return this;
    }

    @Override
    public VertexConsumer setNormal(float x, float y, float z) {
        return this;
    }

    @Override
    public VertexConsumer setLineWidth(float width) {
        return this;
    }

    @Override
    public void submitShadow(PoseStack poseStack, float radius, List<EntityRenderState.ShadowPiece> pieces) {
    }

    @Override
    public void submitNameTag(PoseStack poseStack, Vec3 attachment, int offset, Component name, boolean seeThrough,
            int lightCoords, CameraRenderState cameraState) {
    }

    @Override
    public void submitText(PoseStack poseStack, float x, float y, FormattedCharSequence string, boolean dropShadow,
            Font.DisplayMode displayMode, int lightCoords, int color, int backgroundColor, int outlineColor) {
    }

    @Override
    public void submitTextBackground(PoseStack poseStack, float x0, float y0, float x1, float y1, int color,
            Font.DisplayMode displayMode, int lightCoords) {
    }

    @Override
    public void submitFlame(PoseStack poseStack, EntityRenderState renderState, Quaternionf rotation) {
    }

    @Override
    public void submitLeash(PoseStack poseStack, EntityRenderState.LeashState leashState) {
    }

    @Override
    public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType,
            int lightCoords, int overlayCoords, int tintedColor,
            ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
    }

    @Override
    public void submitMovingBlock(PoseStack poseStack, MovingBlockRenderState state, int outlineColor) {
    }

    @Override
    public void submitBlockModel(PoseStack poseStack, RenderType renderType, List<BlockStateModelPart> parts,
            int[] tintLayers, int lightCoords, int overlayCoords, int outlineColor) {
    }

    @Override
    public void submitBreakingBlockModel(PoseStack poseStack, List<BlockStateModelPart> parts, int progress,
            boolean isBlockTranslucent) {
    }

    @Override
    public void submitShapeOutline(PoseStack poseStack, VoxelShape shape, RenderType renderType, int color,
            float width, boolean afterTerrain) {
    }

    @Override
    public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext, int lightCoords, int overlayCoords,
            int outlineColor, int[] tintLayers, ItemQuads quads, ItemStackRenderState.FoilType foilType) {
    }

    @Override
    public void submitQuadParticleGroup(QuadParticleRenderState particles) {
    }

    @Override
    public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group group, CameraRenderState cameraState,
            boolean onTop) {
    }
}
