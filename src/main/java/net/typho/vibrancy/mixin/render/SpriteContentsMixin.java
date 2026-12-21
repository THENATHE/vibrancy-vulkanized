package net.typho.vibrancy.mixin.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.util.ARGB;
import net.typho.vibrancy.ext.SpriteContentsExt;
import org.spongepowered.asm.mixin.*;

import java.util.Iterator;

@Mixin(SpriteContents.class)
public class SpriteContentsMixin implements SpriteContentsExt {
    @Shadow
    @Final
    private int width;
    @Shadow
    @Final
    private int height;
    @Shadow
    @Final
    @Mutable
    private SpriteContents.AnimatedTexture animatedTexture;
    @Shadow
    @Final
    private Transparency transparency;
    @Shadow
    @Final
    private NativeImage originalImage;
    @Unique
    private Boolean vibrancy$isMeaningfullyAnimated;

    @Unique
    private boolean vibrancy$computeMeaningfullyAnimated() {
        if (animatedTexture == null || animatedTexture.frames.size() <= 1) {
            return false;
        }

        if (transparency.hasTranslucent()) {
            return true;
        }

        Iterator<SpriteContents.FrameInfo> iterator = animatedTexture.frames.iterator();
        SpriteContents.FrameInfo first = iterator.next();
        int firstX = animatedTexture.getFrameX(first.index()) * width;
        int firstY = animatedTexture.getFrameY(first.index()) * height;

        while (iterator.hasNext()) {
            SpriteContents.FrameInfo frame = iterator.next();
            int frameX = animatedTexture.getFrameX(frame.index()) * width;
            int frameY = animatedTexture.getFrameY(frame.index()) * height;

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    int firstColor = originalImage.getPixel(x + firstX, y + firstY);
                    int currentColor = originalImage.getPixel(x + frameX, y + frameY);

                    if (ARGB.alpha(firstColor) != ARGB.alpha(currentColor)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    // computed on first use, most animated sprites are never near a light
    @Override
    public boolean vibrancy$isMeaningfullyAnimated() {
        if (vibrancy$isMeaningfullyAnimated == null) {
            vibrancy$isMeaningfullyAnimated = vibrancy$computeMeaningfullyAnimated();
        }

        return vibrancy$isMeaningfullyAnimated;
    }

    @Override
    public void vibrancy$animatedTexture(SpriteContents.AnimatedTexture animatedTexture) {
        this.animatedTexture = animatedTexture;
        vibrancy$isMeaningfullyAnimated = null;
    }
}
