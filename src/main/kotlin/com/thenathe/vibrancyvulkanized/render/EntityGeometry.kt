package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.compat.Offenders
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.StagedVertexBuffer
import net.minecraft.client.renderer.SubmitNodeStorage
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.feature.BlockModelFeatureRenderer
import net.minecraft.client.renderer.feature.CustomFeatureRenderer
import net.minecraft.client.renderer.feature.FeatureFrameContext
import net.minecraft.client.renderer.feature.FeatureRendererType
import net.minecraft.client.renderer.feature.ItemFeatureRenderer
import net.minecraft.client.renderer.feature.ModelFeatureRenderer
import net.minecraft.client.renderer.feature.MovingBlockFeatureRenderer
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer
import net.minecraft.client.renderer.feature.submit.SubmitNode
import net.minecraft.client.renderer.rendertype.PreparedRenderType
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.typho.vibrancy.ext.EntityRenderStateExt
import net.typho.vibrancy.storage.RaytracedLight
import java.util.IdentityHashMap

/**
 * Models of entities and block entities for this frame, in one vertex buffer that is separate from the game's. Vertices are
 * relative to the camera and not rotated.
 */
object EntityGeometry {
    private const val MAX_ENTRIES = 256
    /** Same as the game's own models. */
    const val CUTOUT = 0.1f
    const val TINT_CUTOFF = 0.95f
    const val NO_ENTITY = -1

    // parts of render type names that are effects rather than something light falls on
    private val ignoredRenderTypes = listOf(
        "beacon_beam", "glint", "lightning", "end_portal", "end_gateway", "leash", "crumbling", "water_mask", "outline", "text",
        "lines", "entity_shadow", "energy_swirl", "breeze_wind", "end_crystal_beam", "eyes"
    )

    class Entry(
        @JvmField
        val bounds: AABB,
        /** False for what is only there because its shadow might be on screen. */
        @JvmField
        val isVisible: Boolean,
        internal val canCastTint: Boolean,
        /** [NO_ENTITY] for block entities. */
        @JvmField
        val entityId: Int,
        /** An [EntityType] or [BlockEntityType]. */
        internal val type: Any,
        internal val submit: (PoseStack, SubmitNodeStorage) -> Unit
    ) {
        /** Where this is in [entries]. */
        @JvmField
        var index = 0

        var hasSolidDraws = false
            private set
        var hasTranslucentDraws = false
            private set
        var castsTint = false
            private set

        val hasDraws: Boolean
            get() = hasSolidDraws || hasTranslucentDraws

        fun hasDraws(translucent: Boolean) = if (translucent) hasTranslucentDraws else hasSolidDraws

        internal fun onDrawAdded(batch: EntityBatch) {
            if (batch.key.isTranslucent) {
                hasTranslucentDraws = true
            } else {
                hasSolidDraws = true
            }

            castsTint = castsTint || batch.key.castsTint
        }

        fun isReachedBy(light: RaytracedLight) = CubeShadowProjection.isInRadius(
            light.info.radius.toDouble(),
            bounds.minX - light.x,
            bounds.minY - light.y,
            bounds.minZ - light.z,
            bounds.maxX - light.x,
            bounds.maxY - light.y,
            bounds.maxZ - light.z
        )

        /** See [CubeShadowProjection.facesOf]. */
        fun facesSeenFrom(light: RaytracedLight) = CubeShadowProjection.facesOf(
            bounds.minX - light.x,
            bounds.minY - light.y,
            bounds.minZ - light.z,
            bounds.maxX - light.x,
            bounds.maxY - light.y,
            bounds.maxZ - light.z
        )
    }

    /** One of the game's feature renderers, with what it has to build for the current entry. */
    private class ModelBuilder(val renderer: RenderTypeFeatureRenderer<*>) {
        val submits = ArrayList<SubmitNode>()
    }

    /** The game has drawn most of these before in this frame, but not all, and never twice. */
    private val offenders = Offenders<Any>("nothing of its kind casts shadows or is lit by the mod until resources are reloaded") {
        when (it) {
            is EntityType<*> -> "The renderer of the entity ${EntityType.getKey(it)}"
            is BlockEntityType<*> -> "The renderer of the block entity ${BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(it)}"
            else -> it.toString()
        }
    }

    private var stagedVertices: StagedVertexBuffer? = null
    private val vertices: StagedVertexBuffer
        get() = stagedVertices ?: StagedVertexBuffer({ "Vibrancy entities" }, 1 shl 20).also { stagedVertices = it }
    private var storage = SubmitNodeStorage()
    private val buildersByType: Map<FeatureRendererType<*>, ModelBuilder> = mapOf(
        ModelFeatureRenderer.TYPE to ModelBuilder(ModelFeatureRenderer()),
        BlockModelFeatureRenderer.TYPE to ModelBuilder(BlockModelFeatureRenderer()),
        ItemFeatureRenderer.TYPE to ModelBuilder(ItemFeatureRenderer()),
        MovingBlockFeatureRenderer.TYPE to ModelBuilder(MovingBlockFeatureRenderer()),
        CustomFeatureRenderer.TYPE to ModelBuilder(CustomFeatureRenderer())
    )
    private val builders = buildersByType.values.toList()

    private var uploaded = false

    var entries: List<Entry> = listOf()
        private set

    private val batchesByKey = HashMap<EntityBatch.Key, EntityBatch>()
    private val byFormat = Comparator<EntityBatch> { a, b -> System.identityHashCode(a.key.format).compareTo(System.identityHashCode(b.key.format)) }

    /** Everything there is to draw of [entries], those with the same vertex format next to each other. */
    var batches: List<EntityBatch> = listOf()
        private set

    // what is known about render types and pipelines, of which there are only as many as the game and mods define
    private val litRenderTypes = HashMap<String, Boolean>()
    private val blendedPipelines = IdentityHashMap<RenderPipeline, Boolean>()

    // kept for the next frame
    private val extractedEntities = IntOpenHashSet()
    private val extractedBlockEntities = LongOpenHashSet()

    // debug info
    var lastEntryCount = 0
        private set

    /**
     * Takes over what the game extracted, and adds what is close enough to cast a shadow into view but isn't on screen
     * itself. [reach] tells for a box if any light that casts entity shadows could reach it. Entities on screen that are
     * closer than [litDistance] are wanted anyway.
     */
    fun extract(camera: Vec3, searchDistance: Int, litDistance: Int, reach: (AABB) -> Boolean) {
        entries = listOf()

        if (searchDistance <= 0 && litDistance <= 0) {
            return
        }

        val found = ArrayList<Entry>()

        if (VibrancySettings.entityShadowsEnabled) {
            extractEntities(camera, searchDistance, litDistance, reach, found)
        }

        if (VibrancySettings.blockEntityShadowsEnabled) {
            extractBlockEntities(camera, searchDistance, reach, found)
        }

        entries = if (found.size <= MAX_ENTRIES) found else found.sortedBy { it.bounds.distanceToSqr(camera) }.take(MAX_ENTRIES)
        entries.forEachIndexed { index, entry -> entry.index = index }
    }

    private fun extractEntities(camera: Vec3, searchDistance: Int, litDistance: Int, reach: (AABB) -> Boolean, output: MutableList<Entry>) {
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val levelState = minecraft.gameRenderer.gameRenderState().levelRenderState
        val dispatcher = minecraft.levelRenderer.entityRenderDispatcher()
        extractedEntities.clear()

        fun add(state: EntityRenderState, isVisible: Boolean) {
            if (state.entityType in offenders) {
                return
            }

            val halfWidth = state.boundingBoxWidth / 2.0 + 0.5
            val bounds = AABB(
                state.x - halfWidth,
                state.y - 0.5,
                state.z - halfWidth,
                state.x + halfWidth,
                state.y + state.boundingBoxHeight + 0.5,
                state.z + halfWidth
            )

            if (!reach(bounds) && !(isVisible && bounds.distanceToSqr(camera) <= litDistance * litDistance)) {
                return
            }

            // skins are drawn as translucent too, but hardly ever are
            output.add(Entry(bounds, isVisible, state !is AvatarRenderState, (state as EntityRenderStateExt).`vibrancy$getEntityId`(), state.entityType) { poseStack, storage ->
                dispatcher.submit(state, levelState.cameraRenderState, state.x - camera.x, state.y - camera.y, state.z - camera.z, poseStack, storage)
            })
        }

        for (state in levelState.entityRenderStates) {
            extractedEntities.add((state as EntityRenderStateExt).`vibrancy$getEntityId`())
            VanillaEntityShadows.update(state, camera)
            add(state, true)
        }

        val tickRateManager = level.tickRateManager()

        for (entity in level.entitiesForRendering()) {
            if (extractedEntities.contains(entity.id) || entity.isSpectator || entity.distanceToSqr(camera) > searchDistance * searchDistance || !reach(entity.boundingBox.inflate(0.5))) {
                continue
            }

            val partialTick = minecraft.deltaTracker.getGameTimeDeltaPartialTick(!tickRateManager.isEntityFrozen(entity))
            offenders.guard(entity.type) { add(dispatcher.extractEntity(entity, partialTick), false) }
        }
    }

    private fun extractBlockEntities(camera: Vec3, searchDistance: Int, reach: (AABB) -> Boolean, output: MutableList<Entry>) {
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val levelState = minecraft.gameRenderer.gameRenderState().levelRenderState
        val dispatcher = minecraft.levelRenderer.blockEntityRenderDispatcher()
        extractedBlockEntities.clear()

        fun add(state: BlockEntityRenderState, isVisible: Boolean) {
            val pos = state.blockPos
            val bounds = AABB(pos).inflate(1.0)

            if (!reach(bounds) || state.blockEntityType in offenders) {
                return
            }

            output.add(Entry(bounds, isVisible, true, NO_ENTITY, state.blockEntityType) { poseStack, storage ->
                poseStack.pushPose()
                poseStack.translate(pos.x - camera.x, pos.y - camera.y, pos.z - camera.z)
                dispatcher.submit(state, poseStack, storage, levelState.cameraRenderState)
                poseStack.popPose()
            })
        }

        for (state in levelState.blockEntityRenderStates) {
            extractedBlockEntities.add(state.blockPos.asLong())
            add(state, true)
        }

        val partialTick = minecraft.deltaTracker.getGameTimeDeltaPartialTick(false)
        val center = BlockPos.containing(camera)

        for (chunkX in ((center.x - searchDistance) shr 4)..((center.x + searchDistance) shr 4)) {
            for (chunkZ in ((center.z - searchDistance) shr 4)..((center.z + searchDistance) shr 4)) {
                val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ) ?: continue

                for ((pos, blockEntity) in chunk.blockEntities) {
                    if (extractedBlockEntities.contains(pos.asLong()) || pos.distToCenterSqr(camera) > searchDistance * searchDistance || !reach(AABB(pos).inflate(1.0))) {
                        continue
                    }

                    val renderer = dispatcher.getRenderer<BlockEntity, BlockEntityRenderState>(blockEntity) ?: continue
                    offenders.guard(blockEntity.type) {
                        dispatcher.tryExtractRenderState<BlockEntity, BlockEntityRenderState>(blockEntity, partialTick, null, renderer.shouldRenderOffScreen())?.let { add(it, false) }
                    }
                }
            }
        }
    }

    /** Builds and uploads the models of everything extracted. Outside of render passes. */
    fun build() {
        if (entries.isEmpty()) {
            return
        }

        val minecraft = Minecraft.getInstance()
        val context = FeatureFrameContext(
            minecraft.gameRenderer.gameRenderState().optionsRenderState,
            minecraft.font,
            minecraft.modelManager.blockStateModelSet,
            minecraft.blockColors,
            minecraft.textureManager,
            minecraft.atlasManager,
            minecraft.gameRenderer.lightmap(),
            vertices
        )
        val poseStack = PoseStack()

        builders.forEach { it.renderer.beginPrepare(context) }

        if (!entries.all { entry -> offenders.guard(entry.type) { buildModels(context, poseStack, entry) } }) {
            discard()
            return
        }

        builders.forEach { it.renderer.finishPrepare(context) }
        vertices.upload()
        finishBatches()
        uploaded = true
    }

    private fun buildModels(context: FeatureFrameContext, poseStack: PoseStack, entry: Entry) {
        entry.submit(poseStack, storage)

        storage.drainPhases { phase ->
            phase.sortInto { submit, _ ->
                buildersByType[submit.featureType()]?.submits?.add(submit)
            }
        }

        for (builder in builders) {
            if (builder.submits.isNotEmpty()) {
                prepare(context, builder, entry)
            }
        }
    }

    /**
     * After an error in one of the models, which can leave half a vertex behind that the next one would go on with. Costs one
     * frame without any, as the offender is left out of the following ones.
     */
    private fun discard() {
        entries = listOf()
        batchesByKey.clear()
        builders.forEach { it.submits.clear() }
        storage = SubmitNodeStorage()
        close()
    }

    private fun prepare(context: FeatureFrameContext, builder: ModelBuilder, entry: Entry) {
        @Suppress("UNCHECKED_CAST")
        val renderer = builder.renderer as RenderTypeFeatureRenderer<SubmitNode>
        renderer.prepareGroup(context, builder.submits, false)

        val group = renderer.groups.last()

        for (i in group.draws.indices) {
            val renderType = group.drawRenderTypes[i]
            val draw = group.draws[i]
            val texture = baseTexture(renderType)

            if (texture == null || !isLit(renderType, draw)) {
                continue
            }

            val isBlended = isBlended(renderType)
            val key = EntityBatch.Key(draw.format, texture.textureView, texture.sampler, isBlended, isBlended && entry.canCastTint)
            val batch = batchesByKey.getOrPut(key) { EntityBatch(key) }

            batch.add(entry, draw)
            entry.onDrawAdded(batch)
        }

        renderer.groups.clear()
        builder.submits.clear()
    }

    /** Textures and skins come and go, so batches that nothing used this time are not kept. */
    private fun finishBatches() {
        batchesByKey.values.removeIf { it.size == 0 }
        batches = batchesByKey.values.sortedWith(byFormat)
        batches.forEach { it.onUploaded() }
        // models that the game sorts by distance bring their own indices, but here all are drawn with the shared ones
        QuadIndices.upload()
    }

    private fun baseTexture(renderType: PreparedRenderType) = renderType.textures.firstOrNull { it.name == "Sampler0" }

    private fun isBlended(renderType: PreparedRenderType): Boolean {
        val pipeline = renderType.pipelineProvider.apply(null) ?: return true
        return blendedPipelines.getOrPut(pipeline) { pipeline.colorTargetStates.any { it?.blendFunction()?.isPresent == true } }
    }

    private fun isLit(renderType: PreparedRenderType, draw: StagedVertexBuffer.Draw) =
        draw.primitiveTopology == PrimitiveTopology.QUADS &&
            draw.format.contains("Position") &&
            draw.format.contains("UV0") &&
            litRenderTypes.getOrPut(renderType.name) { ignoredRenderTypes.none { it in renderType.name } }

    /**
     * Binds the vertices of all [batches]. Has to follow the pipeline, whose vertex format decides how they are read. Every
     * draw is a list of quads from the start of the shared indices.
     */
    fun bindVertices(pass: RenderPass) {
        pass.setVertexBuffer(0, (vertices.currentVertexBuffer ?: return).slice())
        QuadIndices.bind(pass)
    }

    /**
     * Calls [draw] for all [batches] that are [wanted][isWanted], with a [pipeline] for their vertex format and their vertices
     * bound. That only happens again when the format changes. Those whose pipeline doesn't work on this device are left out,
     * after a call to [onRejected].
     */
    inline fun drawBatches(
        pass: RenderPass,
        isWanted: (EntityBatch) -> Boolean,
        pipeline: (VertexFormat) -> RenderPipeline,
        onRejected: () -> Unit = {},
        draw: (EntityBatch) -> Unit
    ) {
        var format: VertexFormat? = null
        var isUsable = false

        for (batch in batches) {
            if (!isWanted(batch)) {
                continue
            }

            if (batch.key.format !== format) {
                format = batch.key.format
                isUsable = LightPipelines.use(pass, pipeline(batch.key.format))

                if (isUsable) {
                    bindVertices(pass)
                } else {
                    onRejected()
                }
            }

            if (isUsable) {
                draw(batch)
            }
        }
    }

    /** After the last draw of the frame. */
    fun endFrame() {
        lastEntryCount = entries.size
        entries = listOf()
        batches = listOf()
        batchesByKey.values.forEach { it.clear() }

        if (uploaded) {
            vertices.endFrame()
            uploaded = false
        }
    }

    /** Lets go of the textures that batches were made for. Everything else is only kept for a frame. */
    fun stop() {
        batchesByKey.clear()
    }

    /** Mods can load other models with other resources. */
    fun retry() = offenders.clear()

    fun close() {
        stagedVertices?.close()
        stagedVertices = null
    }
}
