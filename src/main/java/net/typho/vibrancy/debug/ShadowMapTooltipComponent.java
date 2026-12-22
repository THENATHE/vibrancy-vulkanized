package net.typho.vibrancy.debug;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;

public class ShadowMapTooltipComponent implements ClientTooltipComponent {
    public final GpuTextureView texture;
    public final int width;
    public final float scale;

    public ShadowMapTooltipComponent(GpuTextureView texture, int width) {
        this.texture = texture;
        this.width = width;
        scale = width / (float) texture.getWidth(0);
    }

    @Override
    public int getWidth(Font font) {
        return width;
    }

    @Override
    public int getHeight(Font font) {
        return (int) (texture.getHeight(0) * scale);
    }

    @Override
    public void extractImage(Font font, int x, int y, int w, int h, GuiGraphicsExtractor graphics) {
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
        );
    }
}
