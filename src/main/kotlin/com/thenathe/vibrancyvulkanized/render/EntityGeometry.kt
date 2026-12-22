package com.thenathe.vibrancyvulkanized.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.textures.FilterMode
import com.thenathe.vibrancyvulkanized.VibrancySettings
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
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.storage.RaytracedLight

/**
 * Models of entities and block entities for this frame, in one vertex buffer that is separate from the game's. Vertices are
 * relative to the camera and not rotated.
 */
object EntityGeometry {
    private const val MAX_ENTRIES = 256
    /** Same as the game's own models. */
    const val CUTOUT = 0.1f
    private const val TINT_CUTOFF = 0.95f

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
        /** Null for block entities. */
        @JvmField
        val entityId: Int?,
        internal val submit: (PoseStack, SubmitNodeStorage) -> Unit
    ) {
        var draws: List<Draw> = listOf()
            internal set

        val castsTint: Boolean
            get() = draws.any { it.castsTint }

        fun hasDraws(translucent: Boolean) = draws.any { it.isTranslucent == translucent }
    }

    class Draw(
        @JvmField
        val format: VertexFormat,
        private val renderType: PreparedRenderType,
        private val stagedDraw: StagedVertexBuffer.Draw,
        /** Drawn after everything solid, and blended with it. */
        @JvmField
        val isTranslucent: Boolean,
        /** Lets light through where it is translucent. */
        @JvmField
        val castsTint: Boolean
    ) {
        /** The alpha from which it stops light entirely. */
        val shadowCutoff: Float
            get() = if (castsTint) TINT_CUTOFF else CUTOUT

        private val texture = renderType.textures.first { it.name == "Sampler0" }
        private val material = EntityMaterials.of(texture.textureView)

        fun draw(pass: RenderPass) {
            val info = vertices.getExecuteInfo(stagedDraw) ?: return

            pass.setUniform("u_BlockTex", texture.textureView, texture.sampler)
            pass.setVertexBuffer(0, info.vertexBuffer.slice())
            pass.setIndexBuffer(info.indexBuffer(), info.indexType)
            pass.drawIndexed(info.indexCount, 1, info.firstIndex, info.baseVertex, 0)
            Vibrancy.drawCallsThisFrame++
        }

        fun bindMaterial(pass: RenderPass) {
            pass.setUniform("u_MaterialTex", material, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST))
        }
    }

    private val vertices by lazy { StagedVertexBuffer({ "Vibrancy entities" }, 1 shl 20) }
    private val storage = SubmitNodeStorage()
    private val renderers: Map<FeatureRendererType<*>, RenderTypeFeatureRenderer<*>> = mapOf(
        ModelFeatureRenderer.TYPE to ModelFeatureRenderer(),
        BlockModelFeatureRenderer.TYPE to BlockModelFeatureRenderer(),
        ItemFeatureRenderer.TYPE to ItemFeatureRenderer(),
        MovingBlockFeatureRenderer.TYPE to MovingBlockFeatureRenderer(),
        CustomFeatureRenderer.TYPE to CustomFeatureRenderer()
    )

    private var uploaded = false

    var entries: List<Entry> = listOf()
        private set

    // debug info
    var lastEntryCount = 0
        private set

    /** Entities a light can reach, in the order they were found. */
    fun near(light: RaytracedLight): List<Entry> = entries.filter {
        it.draws.isNotEmpty() && CubeShadowProjection.isInRadius(
            light.info.radius.toDouble(),
            it.bounds.minX - light.x,
            it.bounds.minY - light.y,
            it.bounds.minZ - light.z,
            it.bounds.maxX - light.x,
            it.bounds.maxY - light.y,
            it.bounds.maxZ - light.z
        )
    }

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
    }

    private fun extractEntities(camera: Vec3, searchDistance: Int, litDistance: Int, reach: (AABB) -> Boolean, output: MutableList<Entry>) {
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val levelState = minecraft.gameRenderer.gameRenderState().levelRenderState
        val dispatcher = minecraft.levelRenderer.entityRenderDispatcher()
        val extracted = HashSet<Int>()

        fun add(state: EntityRenderState, isVisible: Boolean) {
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
            output.add(Entry(bounds, isVisible, state !is AvatarRenderState, state.getData(Vibrancy.entityIdRenderStateKey)) { poseStack, storage ->
                dispatcher.submit(state, levelState.cameraRenderState, state.x - camera.x, state.y - camera.y, state.z - camera.z, poseStack, storage)
            })
        }

        for (state in levelState.entityRenderStates) {
            state.getData(Vibrancy.entityIdRenderStateKey)?.let { extracted.add(it) }
            VanillaEntityShadows.update(state, camera)
            add(state, true)
        }

        val tickRateManager = level.tickRateManager()

        for (entity in level.entitiesForRendering()) {
            if (entity.id in extracted || entity.isSpectator || entity.distanceToSqr(camera) > searchDistance * searchDistance || !reach(entity.boundingBox.inflate(0.5))) {
                continue
            }

            val partialTick = minecraft.deltaTracker.getGameTimeDeltaPartialTick(!tickRateManager.isEntityFrozen(entity))
            add(dispatcher.extractEntity(entity, partialTick), false)
        }
    }

    private fun extractBlockEntities(camera: Vec3, searchDistance: Int, reach: (AABB) -> Boolean, output: MutableList<Entry>) {
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val levelState = minecraft.gameRenderer.gameRenderState().levelRenderState
        val dispatcher = minecraft.levelRenderer.blockEntityRenderDispatcher()
        val extracted = HashSet<BlockPos>()

        fun add(state: BlockEntityRenderState, isVisible: Boolean) {
            val pos = state.blockPos
            val bounds = AABB(pos).inflate(1.0)

            if (!reach(bounds)) {
                return
            }

            output.add(Entry(bounds, isVisible, true, null) { poseStack, storage ->
                poseStack.pushPose()
                poseStack.translate(pos.x - camera.x, pos.y - camera.y, pos.z - camera.z)
                dispatcher.submit(state, poseStack, storage, levelState.cameraRenderState)
                poseStack.popPose()
            })
        }

        for (state in levelState.blockEntityRenderStates) {
            extracted.add(state.blockPos)
            add(state, true)
        }

        val partialTick = minecraft.deltaTracker.getGameTimeDeltaPartialTick(false)
        val center = BlockPos.containing(camera)

        for (chunkX in ((center.x - searchDistance) shr 4)..((center.x + searchDistance) shr 4)) {
            for (chunkZ in ((center.z - searchDistance) shr 4)..((center.z + searchDistance) shr 4)) {
                val chunk = level.chunkSource.getChunkNow(chunkX, chunkZ) ?: continue

                for ((pos, blockEntity) in chunk.blockEntities) {
                    if (pos in extracted || pos.distToCenterSqr(camera) > searchDistance * searchDistance || !reach(AABB(pos).inflate(1.0))) {
                        continue
                    }

                    val renderer = dispatcher.getRenderer<BlockEntity, BlockEntityRenderState>(blockEntity) ?: continue
                    dispatcher.tryExtractRenderState<BlockEntity, BlockEntityRenderState>(blockEntity, partialTick, null, renderer.shouldRenderOffScreen())?.let { add(it, false) }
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

        renderers.values.forEach { it.beginPrepare(context) }

        for (entry in entries) {
            entry.submit(poseStack, storage)

            val submits = LinkedHashMap<FeatureRendererType<*>, MutableList<SubmitNode>>()

            storage.drainPhases { phase ->
                phase.sortInto { submit, _ ->
                    if (submit.featureType() in renderers) {
                        submits.getOrPut(submit.featureType()) { mutableListOf() }.add(submit)
                    }
                }
            }

            entry.draws = submits.flatMap { (type, submits) -> prepare(context, renderers.getValue(type), submits, entry.canCastTint) }
        }

        renderers.values.forEach { it.finishPrepare(context) }
        vertices.upload()
        uploaded = true
    }

    private fun prepare(context: FeatureFrameContext, renderer: RenderTypeFeatureRenderer<*>, submits: List<SubmitNode>, canCastTint: Boolean): List<Draw> {
        @Suppress("UNCHECKED_CAST")
        (renderer as RenderTypeFeatureRenderer<SubmitNode>).prepareGroup(context, submits, false)

        val group = renderer.groups.last()
        val draws = group.draws.indices.mapNotNull {
            val renderType = group.drawRenderTypes[it]
            val draw = group.draws[it]

            if (isLit(renderType, draw)) {
                val isBlended = isBlended(renderType)
                Draw(draw.format, renderType, draw, isBlended, isBlended && canCastTint)
            } else null
        }

        renderer.groups.clear()
        return draws
    }

    private fun isBlended(renderType: PreparedRenderType) =
        renderType.pipelineProvider.apply(null)?.colorTargetStates?.any { it?.blendFunction()?.isPresent == true } ?: true

    private fun isLit(renderType: PreparedRenderType, draw: StagedVertexBuffer.Draw) =
        draw.primitiveTopology == PrimitiveTopology.QUADS &&
            draw.format.contains("Position") &&
            draw.format.contains("UV0") &&
            renderType.textures.any { it.name == "Sampler0" } &&
            ignoredRenderTypes.none { it in renderType.name }

    /** After the last draw of the frame. */
    fun endFrame() {
        lastEntryCount = entries.size
        entries = listOf()

        if (uploaded) {
            vertices.endFrame()
            uploaded = false
        }
    }

    fun close() = vertices.close()
}
