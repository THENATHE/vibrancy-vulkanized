package net.typho.vibrancy.debug

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent

open class ShadowMapTooltipComponent(
    @JvmField
    val texture: GpuTextureView,
    @JvmField
    val width: Int
) : ClientTooltipComponent {
    @JvmField
    val scale = width / texture.getWidth(0).toFloat()

    override fun getWidth(font: Font) = width

    override fun getHeight(font: Font) = (texture.getHeight(0) * scale).toInt()

    override fun extractImage(font: Font, x: Int, y: Int, w: Int, h: Int, graphics: GuiGraphicsExtractor) {
        graphics.blit(
            texture,
            RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST),
            x,
            y,
            x + getWidth(font),
            y + getHeight(font),
            0f,
            1f,
            1f, // flip
            0f
        )
    }
}