package com.thenathe.vibrancyvulkanized.surface;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.thenathe.vibrancyvulkanized.compat.Offenders;
import it.unimi.dsi.fastutil.ints.Int2FloatFunction;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.mixin.atlas.SpriteContentsAccessor;
import net.typho.vibrancy.mixin.atlas.TextureAtlasSpriteAccessor;
import org.lwjgl.system.MemoryUtil;

/** A texture with the layout of the block atlas that holds the {@link SurfaceTexels} of every sprite. */
final class SurfaceAtlas implements AutoCloseable {
    /** All sides of a block, and null for quads that aren't at any of them. */
    private static final Direction[] SIDES = Arrays.copyOf(Direction.values(), Direction.values().length + 1);

    private final GpuTexture texture;
    private final GpuTextureView view;

    SurfaceAtlas(TextureAtlas atlas) {
        GpuTexture blockTexture = atlas.getTexture().texture();
        int width = blockTexture.getWidth(0);
        int height = blockTexture.getHeight(0);
        int levels = blockTexture.getMipLevels();
        byte[] texels = draw(atlas, width, height);

        texture = RenderSystem.getDevice().createTexture(
                "Block surfaces",
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                width,
                height,
                1,
                levels
        );

        for (int level = 0; level < levels; level++) {
            upload(texels, level, width, height);

            if (level < levels - 1) {
                texels = SurfaceTexels.halve(width, height, texels);
                width = Math.max(width / 2, 1);
                height = Math.max(height / 2, 1);
            }
        }

        view = RenderSystem.getDevice().createTextureView(texture);
    }

    GpuTextureView view() {
        return view;
    }

    private void upload(byte[] texels, int level, int width, int height) {
        ByteBuffer data = MemoryUtil.memAlloc(texels.length);

        try {
            data.put(texels).flip();
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data, level, 0, 0, 0, width, height);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static byte[] draw(TextureAtlas atlas, int atlasWidth, int atlasHeight) {
        var texels = new byte[atlasWidth * atlasHeight * 4];
        Arrays.fill(texels, (byte) SurfaceTexels.MIDDLE);
        Map<Identifier, SurfaceMaterial> materials = findMaterials();
        TextureAtlas shineAtlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(Vibrancy.materialAtlasId);

        atlas.texturesByName.forEach((name, sprite) -> {
            SpriteContents contents = sprite.contents();
            int width = contents.width();
            int height = contents.height();
            float[] brightness = average(contents, width, height, SurfaceAtlas::brightness);
            float[] shine = average(shineAtlas.getSprite(name).contents(), width, height, color -> ARGB.red(color) / 255.0F);
            SurfaceMaterial material = materials.getOrDefault(name, SurfaceMaterial.FALLBACK);
            byte[] surface = SurfaceTexels.create(width, height, brightness, shine, material);
            // the space around a sprite repeats its edge, so that smaller mip levels don't mix it with anything else
            int padding = ((TextureAtlasSpriteAccessor) sprite).vibrancy$padding();

            for (int y = 0; y < height + 2 * padding; y++) {
                for (int x = 0; x < width + 2 * padding; x++) {
                    int from = Math.clamp(y - padding, 0, height - 1) * width + Math.clamp(x - padding, 0, width - 1);
                    int to = (sprite.getY() + y) * atlasWidth + sprite.getX() + x;
                    System.arraycopy(surface, from * 4, texels, to * 4, 4);
                }
            }
        });

        return texels;
    }

    private static float brightness(int color) {
        if (ARGB.alpha(color) < 26) {
            return Float.NaN;
        }

        return (ARGB.red(color) * 0.3F + ARGB.green(color) * 0.59F + ARGB.blue(color) * 0.11F) / 255.0F;
    }

    /** Over all frames of an animation, which leaves only what stays in place. Null if the size is another one. */
    private static float[] average(SpriteContents contents, int width, int height, Int2FloatFunction value) {
        if (contents.width() != width || contents.height() != height) {
            return null;
        }

        NativeImage image = ((SpriteContentsAccessor) contents).vibrancy$originalImage();
        int columns = image.getWidth() / width;
        int frames = columns * (image.getHeight() / height);
        var averages = new float[width * height];

        for (int index = 0; index < averages.length; index++) {
            float sum = 0.0F;

            for (int frame = 0; frame < frames; frame++) {
                sum += value.get(image.getPixel(frame % columns * width + index % width, frame / columns * height + index / width));
            }

            averages[index] = sum / frames;
        }

        return averages;
    }

    /** Looks up which blocks use a sprite. Where that is more than one, the block it is named after counts, or else the first. */
    private static Map<Identifier, SurfaceMaterial> findMaterials() {
        var models = Minecraft.getInstance().getModelManager();
        var materials = new HashMap<Identifier, SurfaceMaterial>();
        Set<BlockStateModel> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        var parts = new ArrayList<BlockStateModelPart>();
        RandomSource random = RandomSource.create(0);
        var offenders = new Offenders<Identifier>("its textures get a common surface", block -> "The model of the block " + block);

        for (Block block : BuiltInRegistries.BLOCK) {
            Identifier id = BuiltInRegistries.BLOCK.getKey(block);
            SurfaceMaterial material = materialOf(block);

            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                BlockStateModel model = models.getBlockStateModelSet().get(state);

                if (!seen.add(model)) {
                    continue;
                }

                // models of mods can expect to be asked only while a chunk is meshed
                offenders.guard(id, () -> {
                    use(materials, model.particleMaterial().sprite(), id, material);
                    parts.clear();
                    model.collectParts(random, parts);

                    for (BlockStateModelPart part : parts) {
                        for (Direction side : SIDES) {
                            for (var quad : part.getQuads(side)) {
                                use(materials, quad.materialInfo().sprite(), id, material);
                            }
                        }
                    }
                });
            }
        }

        useFluid(materials, Fluids.WATER, Blocks.WATER);
        useFluid(materials, Fluids.LAVA, Blocks.LAVA);
        return materials;
    }

    @SuppressWarnings("deprecation")
    private static void use(Map<Identifier, SurfaceMaterial> materials, TextureAtlasSprite sprite, Identifier block, SurfaceMaterial material) {
        Identifier name = sprite.contents().name();

        if (!sprite.atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS)) {
            return;
        }

        if (name.equals(block.withPrefix("block/"))) {
            materials.put(name, material);
        } else {
            materials.putIfAbsent(name, material);
        }
    }

    private static void useFluid(Map<Identifier, SurfaceMaterial> materials, Fluid fluid, Block block) {
        var model = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(fluid.defaultFluidState());

        for (Material.Baked sprite : new Material.Baked[] {model.stillMaterial(), model.flowingMaterial(), model.overlayMaterial()}) {
            if (sprite != null) {
                materials.put(sprite.sprite().contents().name(), materialOf(block));
            }
        }
    }

    private static SurfaceMaterial materialOf(Block block) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
        String sound = block.defaultBlockState().getSounds().map(sounds -> sounds.identifier().getPath()).orElse(null);
        SurfaceMaterial material = SurfaceMaterial.of(id.getPath(), sound);
        SurfaceFiles.Change change = SurfaceFiles.changes().get(id);

        return change == null ? material : change.apply(material);
    }

    @Override
    public void close() {
        view.close();
        texture.close();
    }
}
