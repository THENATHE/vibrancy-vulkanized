package com.thenathe.vibrancyvulkanized.surface

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import com.thenathe.vibrancyvulkanized.compat.Offenders
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.block.dispatch.BlockStateModel
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart
import net.minecraft.client.renderer.texture.SpriteContents
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.material.Fluids
import net.typho.vibrancy.Vibrancy
import net.typho.vibrancy.mixin.atlas.SpriteContentsAccessor
import net.typho.vibrancy.mixin.atlas.TextureAtlasSpriteAccessor
import org.lwjgl.system.MemoryUtil
import java.util.IdentityHashMap
import kotlin.math.max

/** A texture with the layout of the block atlas that holds the [SurfaceTexels] of every sprite. */
class SurfaceAtlas(atlas: TextureAtlas) : AutoCloseable {
    private val texture: GpuTexture
    val view: GpuTextureView

    init {
        val blockTexture = atlas.texture.texture()
        var width = blockTexture.getWidth(0)
        var height = blockTexture.getHeight(0)
        val levels = blockTexture.mipLevels
        var texels = draw(atlas, width, height)

        texture = RenderSystem.getDevice().createTexture(
            "Block surfaces",
            GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
            GpuFormat.RGBA8_UNORM,
            width,
            height,
            1,
            levels
        )

        for (level in 0 until levels) {
            upload(texels, level, width, height)

            if (level < levels - 1) {
                texels = SurfaceTexels.halve(width, height, texels)
                width = max(width / 2, 1)
                height = max(height / 2, 1)
            }
        }

        view = RenderSystem.getDevice().createTextureView(texture)
    }

    private fun upload(texels: ByteArray, level: Int, width: Int, height: Int) {
        val data = MemoryUtil.memAlloc(texels.size)

        try {
            data.put(texels).flip()
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data, level, 0, 0, 0, width, height)
        } finally {
            MemoryUtil.memFree(data)
        }
    }

    private fun draw(atlas: TextureAtlas, atlasWidth: Int, atlasHeight: Int): ByteArray {
        val texels = ByteArray(atlasWidth * atlasHeight * 4) { SurfaceTexels.MIDDLE.toByte() }
        val materials = findMaterials()
        val shineAtlas = Minecraft.getInstance().atlasManager.getAtlasOrThrow(Vibrancy.materialAtlasId)

        for ((name, sprite) in atlas.texturesByName) {
            val contents = sprite.contents()
            val width = contents.width()
            val height = contents.height()
            val shine = average(shineAtlas.getSprite(name).contents(), width, height) { ARGB.red(it) / 255f }
            val surface = SurfaceTexels.create(width, height, average(contents, width, height, ::brightness)!!, shine, materials[name] ?: SurfaceMaterial.of("", null))
            // the space around a sprite repeats its edge, so that smaller mip levels don't mix it with anything else
            val padding = (sprite as TextureAtlasSpriteAccessor).`vibrancy$padding`()

            for (y in 0 until height + 2 * padding) {
                for (x in 0 until width + 2 * padding) {
                    val from = (y - padding).coerceIn(0, height - 1) * width + (x - padding).coerceIn(0, width - 1)
                    val to = (sprite.y + y) * atlasWidth + sprite.x + x
                    surface.copyInto(texels, to * 4, from * 4, from * 4 + 4)
                }
            }
        }

        return texels
    }

    private fun brightness(color: Int) =
        if (ARGB.alpha(color) < 26) Float.NaN else (ARGB.red(color) * 0.3f + ARGB.green(color) * 0.59f + ARGB.blue(color) * 0.11f) / 255f

    /** Over all frames of an animation, which leaves only what stays in place. Null if the size is another one. */
    private fun average(contents: SpriteContents, width: Int, height: Int, value: (Int) -> Float): FloatArray? {
        if (contents.width() != width || contents.height() != height) {
            return null
        }

        val image: NativeImage = (contents as SpriteContentsAccessor).`vibrancy$originalImage`()
        val columns = image.width / width
        val frames = columns * (image.height / height)

        return FloatArray(width * height) { index ->
            var sum = 0f

            for (frame in 0 until frames) {
                sum += value(image.getPixel(frame % columns * width + index % width, frame / columns * height + index / width))
            }

            sum / frames
        }
    }

    /** Looks up which blocks use a sprite. Where that is more than one, the block it is named after counts, or else the first. */
    @Suppress("DEPRECATION")
    private fun findMaterials(): Map<Identifier, SurfaceMaterial> {
        val models = Minecraft.getInstance().modelManager
        val materials = HashMap<Identifier, SurfaceMaterial>()
        val seen = IdentityHashMap<BlockStateModel, Unit>()
        val parts = ArrayList<BlockStateModelPart>()
        val random = RandomSource.create(0)
        val offenders = Offenders<Identifier>("its textures get a common surface") { "The model of the block $it" }

        fun use(sprite: TextureAtlasSprite, block: Identifier, material: SurfaceMaterial) {
            val name = sprite.contents().name()

            if (sprite.atlasLocation() != TextureAtlas.LOCATION_BLOCKS) {
                return
            }

            if (name == block.withPrefix("block/")) {
                materials[name] = material
            } else {
                materials.putIfAbsent(name, material)
            }
        }

        for (block in BuiltInRegistries.BLOCK) {
            val id = BuiltInRegistries.BLOCK.getKey(block)
            val material = materialOf(block)

            for (state in block.stateDefinition.possibleStates) {
                val model = models.blockStateModelSet.get(state)

                if (seen.put(model, Unit) != null) {
                    continue
                }

                // models of mods can expect to be asked only while a chunk is meshed
                offenders.guard(id) {
                    use(model.particleMaterial().sprite(), id, material)
                    parts.clear()
                    model.collectParts(random, parts)

                    for (part in parts) {
                        for (side in sides) {
                            part.getQuads(side).forEach { use(it.materialInfo().sprite(), id, material) }
                        }
                    }
                }
            }
        }

        for ((fluid, block) in listOf(Fluids.WATER to Blocks.WATER, Fluids.LAVA to Blocks.LAVA)) {
            val model = models.fluidStateModelSet.get(fluid.defaultFluidState())

            for (sprite in listOfNotNull(model.stillMaterial(), model.flowingMaterial(), model.overlayMaterial())) {
                materials[sprite.sprite().contents().name()] = materialOf(block)
            }
        }

        return materials
    }

    private fun materialOf(block: Block): SurfaceMaterial {
        val id = BuiltInRegistries.BLOCK.getKey(block)
        val sound = block.defaultBlockState().sounds.map { it.identifier().path }.orElse(null)
        val material = SurfaceMaterial.of(id.path, sound)

        return SurfaceFiles.changes[id]?.apply(material) ?: material
    }

    override fun close() {
        view.close()
        texture.close()
    }

    companion object {
        /** Null is for quads that aren't at the side of a block. */
        private val sides: List<Direction?> = Direction.entries + null
    }
}
