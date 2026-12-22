package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.renderpearl.api.commands.RenderPass
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.VibrancySettings
import com.thenathe.vibrancyvulkanized.render.EntityGeometry
import com.thenathe.vibrancyvulkanized.render.LightFrame
import com.thenathe.vibrancyvulkanized.render.LightPipelines
import com.thenathe.vibrancyvulkanized.render.PushConstants
import com.thenathe.vibrancyvulkanized.render.QuadDraws
import com.thenathe.vibrancyvulkanized.rt.SurfaceTracer
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import it.unimi.dsi.fastutil.ints.IntArrayList
import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Bounced light in colour on mobs and other entities near the camera, as a part of [TracedIllumination]. Rays bring back the
 * light around the middle of each, and every face gets what comes from the side it looks to. Without this, and further away,
 * bounced light only makes entities brighter, see [AmbientLight.lightCoords].
 */
object EntityIllumination {
    /** Blocks from the camera at which it has faded out. */
    const val DISTANCE = 32
    private const val FADE_LENGTH = 8f
    /** How fast light follows an entity that moves, as a part of the difference per second. */
    private const val FOLLOW_SPEED = 12f
    /** How long it takes until it has caught up. */
    private const val FOLLOW_SECONDS = 0.5f
    /** Blocks that an entity has to move for its light to be worth another look. */
    private const val MOVEMENT = 0.1

    private class Slot(val row: Int) {
        var isUsed = true
        var place = Vec3.ZERO
        /** How much longer to keep following. */
        var secondsLeft = 0f
    }

    private val slots = Int2ObjectOpenHashMap<Slot>()
    private val freeRows = IntArrayList(IntArray(SurfaceTracer.MAX_ENTITIES) { SurfaceTracer.MAX_ENTITIES - 1 - it })
    private var camera = Vec3.ZERO
    private var lastFrame = 0L

    /** Null while entities only get brighter. */
    internal var texture: GpuTextureView? = null
        set(value) {
            field = value

            if (value == null) {
                slots.values.forEach { freeRows.add(it.row) }
                slots.clear()
            }
        }

    /** Models are only there to be drawn again while they cast shadows. */
    val isActive: Boolean
        get() = texture != null && VibrancySettings.entityShadowsEnabled

    /** How much of an entity's bounced light comes from here. */
    @JvmStatic
    fun strengthAt(x: Double, y: Double, z: Double): Float =
        if (isActive) ((DISTANCE - sqrt(camera.distanceToSqr(x, y, z)).toFloat()) / FADE_LENGTH).coerceIn(0f, 1f) else 0f

    /** Entities that stand still in light that stays the same keep what they have. */
    internal fun update(frame: LightFrame, tracer: SurfaceTracer, isLightChanging: Boolean) {
        camera = Vec3(frame.camera.x, frame.camera.y, frame.camera.z)
        val now = System.nanoTime()
        val seconds = min((now - lastFrame) / 1e9f, 0.1f)
        lastFrame = now

        slots.values.forEach { it.isUsed = false }

        for (entity in EntityGeometry.getEntries()) {
            val id = entity.entityId
            val center = entity.bounds.center

            if (id == EntityGeometry.NO_ENTITY || !entity.isVisible || !entity.hasDraws() || strengthAt(center.x, center.y, center.z) <= 0f) {
                continue
            }

            val known = slots[id]
            val slot = known ?: if (freeRows.isEmpty) continue else Slot(freeRows.popInt()).also { slots[id] = it }
            slot.isUsed = true

            if (isLightChanging || slot.place.distanceToSqr(center) > MOVEMENT * MOVEMENT) {
                slot.place = center
                slot.secondsLeft = FOLLOW_SECONDS
            }

            if (slot.secondsLeft > 0f) {
                slot.secondsLeft -= seconds
                tracer.lightEntity(center.x, center.y, center.z, slot.row, if (known == null) 1f else 1 - exp(-seconds * FOLLOW_SPEED))
            }
        }

        slots.values.filterNot { it.isUsed }.forEach { freeRows.add(it.row) }
        slots.values.removeIf { !it.isUsed }
    }

    fun render(pass: RenderPass, translucent: Boolean) {
        val texture = texture

        if (texture == null || !isActive) {
            return
        }

        val nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
        val linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

        pass.setUniform("u_LightTex", Minecraft.getInstance().gameRenderer.lightmap(), linear)
        pass.setUniform("u_EntityLightTex", texture, nearest)

        var format: VertexFormat? = null
        var isUsable = false

        for (batch in EntityGeometry.getBatches()) {
            if (batch.key.isTranslucent != translucent || !batch.hasLightLevel()) {
                continue
            }

            if (batch.key.format !== format) {
                format = batch.key.format
                isUsable = EntityGeometry.usePipeline(pass, LightPipelines.entityIllumination(batch.key.format, translucent))
            }

            if (!isUsable) {
                continue
            }

            batch.bindTexture(pass)

            for (part in 0 until batch.size()) {
                val entity = batch.entry(part)
                val slot = slots[entity.entityId]

                if (slot == null || !entity.isVisible) {
                    continue
                }

                val center = entity.bounds.center
                val strength = AmbientLight.BOUNCE_GAIN * VibrancySettings.globalIlluminationStrength * strengthAt(center.x, center.y, center.z)

                PushConstants.begin()
                    .vec4(slot.row.toFloat(), strength, 0f, 0f)
                    .push(pass)
                batch.collect(part)
                QuadDraws.draw(pass)
            }
        }
    }
}
