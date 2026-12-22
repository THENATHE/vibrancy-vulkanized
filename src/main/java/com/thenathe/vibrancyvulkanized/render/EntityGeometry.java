package com.thenathe.vibrancyvulkanized.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.compat.Offenders;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.BlockModelFeatureRenderer;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.MovingBlockFeatureRenderer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.typho.vibrancy.ext.EntityRenderStateExt;
import net.typho.vibrancy.storage.RaytracedLight;
import org.jspecify.annotations.Nullable;

/**
 * Models of entities and block entities for this frame, in one vertex buffer that is separate from the game's. Vertices are
 * relative to the camera and not rotated.
 */
public final class EntityGeometry {
    private static final int MAX_ENTRIES = 256;
    /** Same as the game's own models. */
    public static final float CUTOUT = 0.1F;
    public static final float TINT_CUTOFF = 0.95F;
    public static final int NO_ENTITY = -1;

    // parts of render type names that are effects rather than something light falls on
    private static final List<String> IGNORED_RENDER_TYPES = List.of(
            "beacon_beam", "glint", "lightning", "end_portal", "end_gateway", "leash", "crumbling", "water_mask", "outline", "text",
            "lines", "entity_shadow", "energy_swirl", "breeze_wind", "end_crystal_beam", "eyes");

    public static final class Entry {
        public final AABB bounds;
        /** False for what is only there because its shadow might be on screen. */
        public final boolean isVisible;
        private final boolean canCastTint;
        /** {@link #NO_ENTITY} for block entities. */
        public final int entityId;
        /** An {@link EntityType} or {@link BlockEntityType}. */
        private final Object type;
        private final BiConsumer<PoseStack, SubmitNodeStorage> submit;

        /** Where this is in {@link #getEntries}. */
        int index;
        private boolean hasSolidDraws;
        private boolean hasTranslucentDraws;
        private boolean castsTint;

        private Entry(AABB bounds, boolean isVisible, boolean canCastTint, int entityId, Object type, BiConsumer<PoseStack, SubmitNodeStorage> submit) {
            this.bounds = bounds;
            this.isVisible = isVisible;
            this.canCastTint = canCastTint;
            this.entityId = entityId;
            this.type = type;
            this.submit = submit;
        }

        public boolean castsTint() {
            return castsTint;
        }

        public boolean hasDraws() {
            return hasSolidDraws || hasTranslucentDraws;
        }

        public boolean hasDraws(boolean translucent) {
            return translucent ? hasTranslucentDraws : hasSolidDraws;
        }

        private void onDrawAdded(EntityBatch batch) {
            if (batch.key.isTranslucent()) {
                hasTranslucentDraws = true;
            } else {
                hasSolidDraws = true;
            }

            castsTint = castsTint || batch.key.castsTint();
        }

        public boolean isReachedBy(RaytracedLight light) {
            return CubeShadowProjection.isInRadius(
                    light.info.radius(),
                    bounds.minX - light.x,
                    bounds.minY - light.y,
                    bounds.minZ - light.z,
                    bounds.maxX - light.x,
                    bounds.maxY - light.y,
                    bounds.maxZ - light.z);
        }

        /** See {@link CubeShadowProjection#facesOf}. */
        public int facesSeenFrom(RaytracedLight light) {
            return CubeShadowProjection.facesOf(
                    bounds.minX - light.x,
                    bounds.minY - light.y,
                    bounds.minZ - light.z,
                    bounds.maxX - light.x,
                    bounds.maxY - light.y,
                    bounds.maxZ - light.z);
        }
    }

    /** One of the game's feature renderers, with what it has to build for the current entry. */
    private static final class ModelBuilder {
        final RenderTypeFeatureRenderer<?> renderer;
        final List<SubmitNode> submits = new ArrayList<>();

        ModelBuilder(RenderTypeFeatureRenderer<?> renderer) {
            this.renderer = renderer;
        }
    }

    /** The game has drawn most of these before in this frame, but not all, and never twice. */
    private static final Offenders<Object> offenders = new Offenders<>(
            "nothing of its kind casts shadows or is lit by the mod until resources are reloaded", EntityGeometry::describe);

    private static @Nullable StagedVertexBuffer stagedVertices;
    private static SubmitNodeStorage storage = new SubmitNodeStorage();
    private static final Map<FeatureRendererType<?>, ModelBuilder> buildersByType = new LinkedHashMap<>();
    private static final List<ModelBuilder> builders;

    static {
        buildersByType.put(ModelFeatureRenderer.TYPE, new ModelBuilder(new ModelFeatureRenderer()));
        buildersByType.put(BlockModelFeatureRenderer.TYPE, new ModelBuilder(new BlockModelFeatureRenderer()));
        buildersByType.put(ItemFeatureRenderer.TYPE, new ModelBuilder(new ItemFeatureRenderer()));
        buildersByType.put(MovingBlockFeatureRenderer.TYPE, new ModelBuilder(new MovingBlockFeatureRenderer()));
        buildersByType.put(CustomFeatureRenderer.TYPE, new ModelBuilder(new CustomFeatureRenderer()));
        builders = List.copyOf(buildersByType.values());
    }

    private static boolean uploaded;

    private static List<Entry> entries = List.of();

    private static final Map<EntityBatch.Key, EntityBatch> batchesByKey = new HashMap<>();
    private static final Comparator<EntityBatch> BY_FORMAT = Comparator.comparingInt(batch -> System.identityHashCode(batch.key.format()));
    private static List<EntityBatch> batches = List.of();

    // what is known about render types and pipelines, of which there are only as many as the game and mods define
    private static final Map<String, Boolean> litRenderTypes = new HashMap<>();
    private static final Map<RenderPipeline, Boolean> blendedPipelines = new IdentityHashMap<>();

    // kept for the next frame
    private static final IntOpenHashSet extractedEntities = new IntOpenHashSet();
    private static final LongOpenHashSet extractedBlockEntities = new LongOpenHashSet();

    // debug info
    private static int lastEntryCount;

    private EntityGeometry() {
    }

    public static List<Entry> getEntries() {
        return entries;
    }

    /**
     * Everything there is to draw of {@link #getEntries}, those with the same vertex format next to each other. A pipeline
     * only fits one format, so whoever draws them asks for another with {@link #usePipeline} whenever the format changes.
     */
    public static List<EntityBatch> getBatches() {
        return batches;
    }

    public static int getLastEntryCount() {
        return lastEntryCount;
    }

    private static String describe(Object type) {
        return switch (type) {
            case EntityType<?> entityType -> "The renderer of the entity " + EntityType.getKey(entityType);
            case BlockEntityType<?> blockEntityType -> "The renderer of the block entity " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntityType);
            default -> type.toString();
        };
    }

    private static StagedVertexBuffer vertices() {
        if (stagedVertices == null) {
            stagedVertices = new StagedVertexBuffer(() -> "Vibrancy entities", 1 << 20);
        }

        return stagedVertices;
    }

    /**
     * Takes over what the game extracted, and adds what is close enough to cast a shadow into view but isn't on screen
     * itself. {@code reach} tells for a box if any light that casts entity shadows could reach it. Entities on screen that are
     * closer than {@code litDistance} are wanted anyway.
     */
    public static void extract(Vec3 camera, int searchDistance, int litDistance, Predicate<AABB> reach) {
        entries = List.of();

        if (searchDistance <= 0 && litDistance <= 0) {
            return;
        }

        List<Entry> found = new ArrayList<>();

        if (VibrancySettings.entityShadowsEnabled) {
            extractEntities(camera, searchDistance, litDistance, reach, found);
        }

        if (VibrancySettings.blockEntityShadowsEnabled) {
            extractBlockEntities(camera, searchDistance, reach, found);
        }

        if (found.size() > MAX_ENTRIES) {
            found.sort(Comparator.comparingDouble(entry -> entry.bounds.distanceToSqr(camera)));
            found = new ArrayList<>(found.subList(0, MAX_ENTRIES));
        }

        entries = found;

        for (int index = 0; index < entries.size(); index++) {
            entries.get(index).index = index;
        }
    }

    private static void extractEntities(Vec3 camera, int searchDistance, int litDistance, Predicate<AABB> reach, List<Entry> output) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;

        if (level == null) {
            return;
        }

        EntityRenderDispatcher dispatcher = minecraft.levelRenderer.entityRenderDispatcher();
        extractedEntities.clear();

        for (EntityRenderState state : levelRenderState(minecraft).entityRenderStates) {
            extractedEntities.add(((EntityRenderStateExt) state).vibrancy$getEntityId());
            VanillaEntityShadows.update(state, camera);
            addEntity(state, true, camera, litDistance, reach, output);
        }

        TickRateManager tickRateManager = level.tickRateManager();

        for (Entity entity : level.entitiesForRendering()) {
            if (extractedEntities.contains(entity.getId())
                    || entity.isSpectator()
                    || entity.distanceToSqr(camera) > searchDistance * searchDistance
                    || !reach.test(entity.getBoundingBox().inflate(0.5))) {
                continue;
            }

            float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(!tickRateManager.isEntityFrozen(entity));

            if (offenders.contains(entity.getType())) {
                continue;
            }

            try {
                addEntity(dispatcher.extractEntity(entity, partialTick), false, camera, litDistance, reach, output);
            } catch (Throwable problem) {
                offenders.onFailure(entity.getType(), problem);
            }
        }
    }

    private static void addEntity(EntityRenderState state, boolean isVisible, Vec3 camera, int litDistance, Predicate<AABB> reach, List<Entry> output) {
        if (offenders.contains(state.entityType)) {
            return;
        }

        double halfWidth = state.boundingBoxWidth / 2.0 + 0.5;
        AABB bounds = new AABB(
                state.x - halfWidth,
                state.y - 0.5,
                state.z - halfWidth,
                state.x + halfWidth,
                state.y + state.boundingBoxHeight + 0.5,
                state.z + halfWidth);

        if (!reach.test(bounds) && !(isVisible && bounds.distanceToSqr(camera) <= litDistance * litDistance)) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        LevelRenderState levelState = levelRenderState(minecraft);
        EntityRenderDispatcher dispatcher = minecraft.levelRenderer.entityRenderDispatcher();
        // skins are drawn as translucent too, but hardly ever are
        boolean canCastTint = !(state instanceof AvatarRenderState);
        int entityId = ((EntityRenderStateExt) state).vibrancy$getEntityId();

        output.add(new Entry(bounds, isVisible, canCastTint, entityId, state.entityType, (poseStack, storage) -> dispatcher.submit(
                state, levelState.cameraRenderState, state.x - camera.x, state.y - camera.y, state.z - camera.z, poseStack, storage)));
    }

    private static void extractBlockEntities(Vec3 camera, int searchDistance, Predicate<AABB> reach, List<Entry> output) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;

        if (level == null) {
            return;
        }

        BlockEntityRenderDispatcher dispatcher = minecraft.levelRenderer.blockEntityRenderDispatcher();
        extractedBlockEntities.clear();

        for (BlockEntityRenderState state : levelRenderState(minecraft).blockEntityRenderStates) {
            extractedBlockEntities.add(state.blockPos.asLong());
            addBlockEntity(state, true, camera, reach, output);
        }

        float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        BlockPos center = BlockPos.containing(camera);

        for (int chunkX = (center.getX() - searchDistance) >> 4; chunkX <= (center.getX() + searchDistance) >> 4; chunkX++) {
            for (int chunkZ = (center.getZ() - searchDistance) >> 4; chunkZ <= (center.getZ() + searchDistance) >> 4; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);

                if (chunk == null) {
                    continue;
                }

                for (Map.Entry<BlockPos, BlockEntity> entry : chunk.getBlockEntities().entrySet()) {
                    BlockPos pos = entry.getKey();

                    if (extractedBlockEntities.contains(pos.asLong())
                            || pos.distToCenterSqr(camera) > searchDistance * searchDistance
                            || !reach.test(new AABB(pos).inflate(1.0))) {
                        continue;
                    }

                    extractBlockEntity(dispatcher, entry.getValue(), partialTick, camera, reach, output);
                }
            }
        }
    }

    private static void extractBlockEntity(BlockEntityRenderDispatcher dispatcher, BlockEntity blockEntity, float partialTick, Vec3 camera, Predicate<AABB> reach, List<Entry> output) {
        BlockEntityRenderer<BlockEntity, BlockEntityRenderState> renderer = dispatcher.getRenderer(blockEntity);

        if (renderer == null || offenders.contains(blockEntity.getType())) {
            return;
        }

        try {
            BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTick, null, renderer.shouldRenderOffScreen());

            if (state != null) {
                addBlockEntity(state, false, camera, reach, output);
            }
        } catch (Throwable problem) {
            offenders.onFailure(blockEntity.getType(), problem);
        }
    }

    private static void addBlockEntity(BlockEntityRenderState state, boolean isVisible, Vec3 camera, Predicate<AABB> reach, List<Entry> output) {
        BlockPos pos = state.blockPos;
        AABB bounds = new AABB(pos).inflate(1.0);

        if (!reach.test(bounds) || offenders.contains(state.blockEntityType)) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        LevelRenderState levelState = levelRenderState(minecraft);
        BlockEntityRenderDispatcher dispatcher = minecraft.levelRenderer.blockEntityRenderDispatcher();

        output.add(new Entry(bounds, isVisible, true, NO_ENTITY, state.blockEntityType, (poseStack, storage) -> {
            poseStack.pushPose();
            poseStack.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
            dispatcher.submit(state, poseStack, storage, levelState.cameraRenderState);
            poseStack.popPose();
        }));
    }

    private static LevelRenderState levelRenderState(Minecraft minecraft) {
        return minecraft.gameRenderer.gameRenderState().levelRenderState;
    }

    /** Builds and uploads the models of everything extracted. Outside of render passes. */
    public static void build() {
        if (entries.isEmpty()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        FeatureFrameContext context = new FeatureFrameContext(
                minecraft.gameRenderer.gameRenderState().optionsRenderState,
                minecraft.font,
                minecraft.getModelManager().getBlockStateModelSet(),
                minecraft.getBlockColors(),
                minecraft.getTextureManager(),
                minecraft.getAtlasManager(),
                minecraft.gameRenderer.lightmap(),
                vertices());
        PoseStack poseStack = new PoseStack();

        for (ModelBuilder builder : builders) {
            builder.renderer.beginPrepare(context);
        }

        for (Entry entry : entries) {
            if (!buildModels(context, poseStack, entry)) {
                discard();
                return;
            }
        }

        for (ModelBuilder builder : builders) {
            builder.renderer.finishPrepare(context);
        }

        vertices().upload();
        finishBatches();
        uploaded = true;
    }

    /** Returns false if that failed, now or for something else of its kind before. */
    private static boolean buildModels(FeatureFrameContext context, PoseStack poseStack, Entry entry) {
        if (offenders.contains(entry.type)) {
            return false;
        }

        try {
            entry.submit.accept(poseStack, storage);

            storage.drainPhases(phase -> phase.sortInto((submit, translucent) -> {
                ModelBuilder builder = buildersByType.get(submit.featureType());

                if (builder != null) {
                    builder.submits.add(submit);
                }
            }));

            for (ModelBuilder builder : builders) {
                if (!builder.submits.isEmpty()) {
                    prepare(context, builder, entry);
                }
            }

            return true;
        } catch (Throwable problem) {
            offenders.onFailure(entry.type, problem);
            return false;
        }
    }

    /**
     * After an error in one of the models, which can leave half a vertex behind that the next one would go on with. Costs one
     * frame without any, as the offender is left out of the following ones.
     */
    private static void discard() {
        entries = List.of();
        batchesByKey.clear();
        builders.forEach(builder -> builder.submits.clear());
        storage = new SubmitNodeStorage();
        close();
    }

    @SuppressWarnings("unchecked")
    private static void prepare(FeatureFrameContext context, ModelBuilder builder, Entry entry) {
        RenderTypeFeatureRenderer<SubmitNode> renderer = (RenderTypeFeatureRenderer<SubmitNode>) builder.renderer;
        renderer.prepareGroup(context, builder.submits, false);

        RenderTypeFeatureRenderer.Group group = renderer.groups.getLast();

        for (int i = 0; i < group.draws.size(); i++) {
            PreparedRenderType renderType = group.drawRenderTypes.get(i);
            StagedVertexBuffer.Draw draw = group.draws.get(i);
            PreparedRenderType.Texture texture = baseTexture(renderType);

            if (texture == null || !isLit(renderType, draw)) {
                continue;
            }

            boolean isBlended = isBlended(renderType);
            EntityBatch.Key key = new EntityBatch.Key(draw.format, texture.textureView(), texture.sampler(), isBlended, isBlended && entry.canCastTint);
            EntityBatch batch = batchesByKey.get(key);

            if (batch == null) {
                batch = new EntityBatch(key);
                batchesByKey.put(key, batch);
            }

            batch.add(entry, draw);
            entry.onDrawAdded(batch);
        }

        renderer.groups.clear();
        builder.submits.clear();
    }

    /** Textures and skins come and go, so batches that nothing used this time are not kept. */
    private static void finishBatches() {
        batchesByKey.values().removeIf(batch -> batch.size() == 0);
        batches = new ArrayList<>(batchesByKey.values());
        batches.sort(BY_FORMAT);
        batches.forEach(EntityBatch::onUploaded);
        // models that the game sorts by distance bring their own indices, but here all are drawn with the shared ones
        QuadIndices.upload();
    }

    private static PreparedRenderType.@Nullable Texture baseTexture(PreparedRenderType renderType) {
        for (PreparedRenderType.Texture texture : renderType.textures()) {
            if (texture.name().equals("Sampler0")) {
                return texture;
            }
        }

        return null;
    }

    private static boolean isBlended(PreparedRenderType renderType) {
        RenderPipeline pipeline = renderType.pipelineProvider().apply(null);

        if (pipeline == null) {
            return true;
        }

        Boolean isBlended = blendedPipelines.get(pipeline);

        if (isBlended == null) {
            isBlended = hasBlending(pipeline);
            blendedPipelines.put(pipeline, isBlended);
        }

        return isBlended;
    }

    private static boolean hasBlending(RenderPipeline pipeline) {
        for (ColorTargetState target : pipeline.getColorTargetStates()) {
            if (target != null && target.blendFunction().isPresent()) {
                return true;
            }
        }

        return false;
    }

    private static boolean isLit(PreparedRenderType renderType, StagedVertexBuffer.Draw draw) {
        if (draw.primitiveTopology != PrimitiveTopology.QUADS || !draw.format.contains("Position") || !draw.format.contains("UV0")) {
            return false;
        }

        Boolean isLit = litRenderTypes.get(renderType.name());

        if (isLit == null) {
            isLit = IGNORED_RENDER_TYPES.stream().noneMatch(renderType.name()::contains);
            litRenderTypes.put(renderType.name(), isLit);
        }

        return isLit;
    }

    /**
     * Binds the vertices of all {@linkplain #getBatches batches}. Has to follow the pipeline, whose vertex format decides how
     * they are read. Every draw is a list of quads from the start of the shared indices.
     */
    private static void bindVertices(RenderPass pass) {
        GpuBuffer buffer = vertices().currentVertexBuffer;

        if (buffer == null) {
            return;
        }

        pass.setVertexBuffer(0, buffer.slice());
        QuadIndices.bind(pass);
    }

    /**
     * Sets a pipeline and binds the vertices for it, which is enough for all batches in a row that have its vertex format.
     * Returns false if it doesn't work on this device, in which case those have to be left out.
     */
    public static boolean usePipeline(RenderPass pass, RenderPipeline pipeline) {
        if (!LightPipelines.use(pass, pipeline)) {
            return false;
        }

        bindVertices(pass);
        return true;
    }

    /** After the last draw of the frame. */
    public static void endFrame() {
        lastEntryCount = entries.size();
        entries = List.of();
        batches = List.of();
        batchesByKey.values().forEach(EntityBatch::clear);

        if (uploaded) {
            vertices().endFrame();
            uploaded = false;
        }
    }

    /** Lets go of the textures that batches were made for. Everything else is only kept for a frame. */
    public static void stop() {
        batchesByKey.clear();
    }

    /** Mods can load other models with other resources. */
    public static void retry() {
        offenders.clear();
    }

    public static void close() {
        if (stagedVertices != null) {
            stagedVertices.close();
            stagedVertices = null;
        }
    }
}
