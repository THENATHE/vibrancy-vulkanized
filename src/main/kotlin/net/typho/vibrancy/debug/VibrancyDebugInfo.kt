package net.typho.vibrancy.debug

import com.thenathe.vibrancyvulkanized.ambient.AmbientLight
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer
import com.thenathe.vibrancyvulkanized.render.DrawMode
import com.thenathe.vibrancyvulkanized.render.EntityGeometry
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps
import com.thenathe.vibrancyvulkanized.render.SkyShadowMapProvider
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas
import com.thenathe.vibrancyvulkanized.rt.RayTracing
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.debug.DebugGroup
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer
import net.minecraft.client.gui.components.debug.DebugScreenEntry
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner
import net.minecraft.network.chat.Component
import net.minecraft.world.level.Level
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.typho.vibrancy.SkyLight
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.storage.SubtleLightSection
import net.typho.vibrancy.storage.SubtleLightStorage
import net.typho.vibrancy.util.ShadowMap
import java.text.NumberFormat

object VibrancyDebugInfo : DebugScreenEntry {
    @JvmField
    val numberFormat = NumberFormat.getInstance()

    private val group = DebugGroup.Builder.titled("Vibrancy").build()

    init {
        numberFormat.setMaximumFractionDigits(2)
    }

    override fun display(
        displayer: DebugScreenDisplayer,
        serverOrClientLevel: Level?,
        clientChunk: LevelChunk?,
        serverChunk: LevelChunk?
    ) {
        val lights = Vibrancy.allBlockLightStorages().flatMap { it.raytracedLights.values }
        val subtleSections = SubtleLightStorage.sections.values

        fun checkCount(type: String, `actual`: Int, expected: Int) {
            if (actual == expected) {
                displayer.addToGroup(group, "- $type: $actual")
            } else {
                displayer.addToGroup(group, "- ${ChatFormatting.RED}${ChatFormatting.BOLD}$type: $actual (Expected $expected! This is a problem, please report it)")
            }
        }

        displayer.addToGroup(group, "- Sections changed: ${Vibrancy.sectionsChangedLastFrame}")
        displayer.addToGroup(group, "- Draw calls: ${Vibrancy.drawCallsThisFrame} (${DrawMode.getCurrent().name.lowercase()})")

        displayer.addToGroup(group, "${ChatFormatting.UNDERLINE}Raytraced Lights")
        displayer.addToGroup(group, "- Collected (this frame): ${BlockLightRenderer.getCollected()} (avg. ${average(lights.map { it.numCollects })})")
        displayer.addToGroup(group, "- Updated (this frame): ${BlockLightRenderer.getShadowMaps().updatedMaps} (avg. ${average(lights.map { it.numUpdates })})")
        displayer.addToGroup(group, "- Entity shadows: ${EntityShadowMaps.getCount()} light(s), ${EntityGeometry.getLastEntryCount()} model(s)")
        displayer.addToGroup(group, "- Ray tracing: ${BlockLightRenderer.getVisible().count(BlockLightRenderer::isTraced)} on screen, ${RayTracing.describe()}")
        displayer.addToGroup(group, "- Rendered: ${BlockLightRenderer.getRendered()}/${BlockLightRenderer.getTotal()}")

        displayer.addToGroup(group, "${ChatFormatting.UNDERLINE}Smooth Light and Global Illumination")
        displayer.addToGroup(group, "- ${AmbientLight.describe()}")

        displayer.addToGroup(group, "${ChatFormatting.UNDERLINE}Subtle Lights")
        displayer.addToGroup(group, "- Updated (this frame): ${SubtleLightStorage.updated} (avg. ${average(subtleSections.map { it.numUpdates })})")
        displayer.addToGroup(group, "- Rendered: ${SubtleLightStorage.rendered}/${subtleSections.size} (${SubtleLightAtlas.getPageCount()} page(s))")

        displayer.addToGroup(group, "${ChatFormatting.UNDERLINE}Sky Light")

        if (SkyLight.isRendered) {
            (SkyLight.shadows as? SkyShadowMapProvider)?.let { displayer.addToGroup(group, "- Updated ${it.updates} times") }
        } else {
            displayer.addToGroup(group, "- Not rendered")
        }

        displayer.addToGroup(group, "${ChatFormatting.UNDERLINE}Memory Usage")
        checkCount("Block lights", RaytracedLight.count, lights.size)
        checkCount("Subtle light sections", SubtleLightSection.count, subtleSections.size)
        displayer.addToGroup(group, "- Shadow maps: ${ShadowMap.count}")
    }

    private fun average(values: List<Int>) = numberFormat.format(if (values.isEmpty()) 0.0 else values.average())

    /** The one the player looks at. */
    private fun selectedLight() = Minecraft.getInstance().hitResult?.let {
        if (it is BlockHitResult && it.type == HitResult.Type.BLOCK) Vibrancy.getBlockLightAt(it.blockPos) else null
    }

    /** Called every tick, so that presses without a selected light aren't kept for the next one. */
    fun handleInput() {
        while (Vibrancy.debugReloadSelectedLight.consumeClick()) {
            selectedLight()?.let {
                it.collectDirty = true
                BlockLightRenderer.invalidate(it)
            }
        }
    }

    @JvmStatic
    fun displayExtra(graphics: GuiGraphicsExtractor) {
        fun line(text: Component) = ClientTooltipComponent.create(text.visualOrderText)

        fun line(text: String) = line(Component.literal(text))

        val hitResult = Minecraft.getInstance().hitResult

        if (hitResult?.type == HitResult.Type.BLOCK) {
            val light = selectedLight()

            if (light != null) {
                val shadows = BlockLightRenderer.getShadowMaps()
                val translucent = shadows.getTranslucentMap(light)
                graphics.tooltip(
                    Minecraft.getInstance().font,
                    buildList {
                        add(line("Raytraced Light at x=${light.pos.x}, y=${light.pos.y}, z=${light.pos.z}"))
                        add(line(Component.literal("- Block: ").append(light.state.block.name)))
                        add(line("- Crosses ${light.sections.size} region(s), ${light.sections.values.sumOf { it.size }} section(s)"))
                        add(line("- Collected ${light.numCollects} times${if (light.collectDirty) " (dirty)" else ""}"))
                        add(line("- Updated ${light.numUpdates} times${if (shadows.getSolidMap(light) != null && shadows.isDirty(light)) " (dirty)" else ""}"))

                        if (light.animatedTextures.isNotEmpty()) {
                            add(line("- ${light.animatedTextures.size} animated texture(s)"))
                        }

                        shadows.getSolidMap(light)?.let {
                            add(line("Shadow Map:"))
                            add(ShadowMapTooltipComponent(it.depth, 288))
                        }

                        add(line(if (translucent == null) "No translucent" else "Has translucent"))
                        translucent?.let { add(ShadowMapTooltipComponent(it.color, 288)) }

                        add(line(Component.literal("Press ").append(Vibrancy.debugReloadSelectedLight.translatedKeyMessage).append(" to force reload this light")))
                    },
                    graphics.guiWidth() / 2,
                    graphics.guiHeight() / 2,
                    DefaultTooltipPositioner.INSTANCE,
                    null,
                    0
                )
            }
        } else if (SkyLight.isRendered) {
            val lookAngle = Minecraft.getInstance().cameraEntity?.lookAngle?.toVector3f()

            if (lookAngle != null && SkyLight.lightDirection.dot(lookAngle) > 0.98f) {
                graphics.tooltip(
                    Minecraft.getInstance().font,
                    buildList {
                        add(line("Sky Light"))
                        add(line("- Direction: ${SkyLight.lightDirection.toString(numberFormat)}"))
                        add(line("- Color: ${SkyLight.lightColor.toString(numberFormat)}"))

                        (SkyLight.shadows as? SkyShadowMapProvider)?.solidMap?.let {
                            add(line("Shadow Map:"))
                            add(ShadowMapTooltipComponent(it.depth, 256))
                        }
                    },
                    graphics.guiWidth() / 2,
                    graphics.guiHeight() / 2,
                    DefaultTooltipPositioner.INSTANCE,
                    null,
                    0
                )
            }
        }
    }
}