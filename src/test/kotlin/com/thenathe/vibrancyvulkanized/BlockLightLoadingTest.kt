package com.thenathe.vibrancyvulkanized

import com.google.gson.JsonParser
import com.thenathe.vibrancyvulkanized.resources.BlockLightFiles
import com.thenathe.vibrancyvulkanized.resources.LegacyBlockLight
import net.minecraft.SharedConstants
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.Bootstrap
import net.minecraft.server.packs.PackLocationInfo
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.PathPackResources
import net.minecraft.server.packs.repository.PackSource
import net.minecraft.server.packs.resources.MultiPackResourceManager
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.typho.vibrancy.BlockLightInfoLoader
import net.typho.vibrancy.BlockLightType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import kotlin.streams.toList

class BlockLightLoadingTest {
    @TempDir
    lateinit var folder: Path

    private fun id(name: String) = Identifier.withDefaultNamespace(name)

    private fun json(text: String) = JsonParser.parseString(text).asJsonObject

    private fun pack(name: String, vararg files: Pair<String, String>): Path {
        val root = folder.resolve(name)

        for ((path, text) in files) {
            val file = root.resolve("assets/minecraft/rtx/$path.json")
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
        }

        return root
    }

    /** The topmost pack is the last. */
    private fun manager(vararg packs: Path): ResourceManager = MultiPackResourceManager(PackType.CLIENT_RESOURCES, packs.map {
        PathPackResources(PackLocationInfo(it.toString(), Component.empty(), PackSource.DEFAULT, Optional.empty()), it)
    })

    private fun raytraced(block: Block) = BlockLightType.Raytraced.registry[block.defaultBlockState()]

    private fun subtle(block: Block) = BlockLightType.Subtle.registry[block.defaultBlockState()]

    @Test
    fun `both formats load`() {
        BlockLightInfoLoader.onResourceManagerReload(manager(pack("both",
            "block_light/stone" to """{"type": "vibrancy:raytraced", "color": [1, 0, 0], "radius": 4}""",
            "block_lights/by_block/dirt" to """{"type": "vibrancy:raytraced_point", "color": [0, 1, 0], "brightness": 0.5, "radius": 8, "flicker": 0.1}""",
            "block_lights/by_block/gravel" to """{"type": "vibrancy:subtle", "shape": 1, "offset": [0.5, 0.2, 0.5], "color": [0, 0, 1], "brightness": 2, "flicker": 0.2}"""
        )))

        assertEquals(4f, raytraced(Blocks.STONE)?.radius)
        assertEquals(8f, raytraced(Blocks.DIRT)?.radius)
        assertEquals(0.5f, raytraced(Blocks.DIRT)?.color?.y())
        assertEquals(0.1f, raytraced(Blocks.DIRT)?.flicker)
        assertEquals(0x0000FF, subtle(Blocks.GRAVEL)!!.color and 0xFFFFFF)
        assertEquals(0.2f, subtle(Blocks.GRAVEL)!!.flicker)
    }

    @Test
    fun `bad files are left out without affecting others`() {
        BlockLightInfoLoader.onResourceManagerReload(manager(pack("bad",
            "block_light/stone" to """{"color": [1, 0, 0]}""",
            "block_light/dirt" to """{"color": """,
            "block_light/sand" to """[]""",
            "block_light/clay" to """{"type": "vibrancy:unknown", "color": [1, 1, 1]}""",
            "block_light/no_such_block" to """{"color": [1, 1, 1]}""",
            "block_lights/by_block/gravel" to """{"type": "vibrancy:raytraced_point", "brightness": 1}""",
            "block_lights/by_block/andesite" to """{"type": 5""",
            "block_lights/by_block/granite" to """{"type": [], "color": [1, 1, 1]}""",
            "block_lights/by_block/diorite" to """{"type": "vibrancy:subtle", "color": [1, 1, 1], "brightness": 1}"""
        )))

        assertNotNull(raytraced(Blocks.STONE))
        assertNotNull(subtle(Blocks.DIORITE))
        assertEquals(Blocks.STONE.stateDefinition.possibleStates.size, BlockLightType.Raytraced.registry.size)
        assertEquals(Blocks.DIORITE.stateDefinition.possibleStates.size, BlockLightType.Subtle.registry.size)
    }

    @Test
    fun `higher packs win whatever their format is`() {
        val v6 = pack("v6",
            "block_light/stone" to """{"color": [1, 0, 0], "radius": 4, "offset": [0, 0, 0]}""",
            "block_light/torch" to """{"color": [1, 0, 0]}"""
        )
        val legacy = pack("legacy",
            "block_lights/by_block/stone" to """{"type": "vibrancy:raytraced_point", "color": [0, 1, 0], "brightness": 1, "radius": 8}""",
            "block_lights/by_block/torch" to """{"type": "vibrancy:raytraced_point", "enabled": false}"""
        )

        BlockLightInfoLoader.onResourceManagerReload(manager(v6, legacy))
        assertEquals(8f, raytraced(Blocks.STONE)?.radius)
        assertEquals(0.5f, raytraced(Blocks.STONE)?.offset?.x(), "an old file replaces what is below it")
        assertNull(raytraced(Blocks.TORCH))

        BlockLightInfoLoader.onResourceManagerReload(manager(legacy, v6))
        assertEquals(4f, raytraced(Blocks.STONE)?.radius)
        assertEquals(1f, raytraced(Blocks.STONE)?.color?.x())
    }

    @Test
    fun `tags apply to their blocks and lose to a block in the same pack`() {
        val lower = pack("lower", "block_light/red_candle" to """{"color": [1, 1, 1]}""")
        val upper = pack("upper",
            "block_lights/by_block_tag/candles" to """{"type": "vibrancy:subtle", "color": [1, 0, 0], "brightness": 1}""",
            "block_lights/by_block/blue_candle" to """{"type": "vibrancy:subtle", "color": [0, 0, 1], "brightness": 1}"""
        )
        val files = BlockLightFiles.read(manager(lower, upper))
        assertTrue(files.usesTags)

        val stacks = files.stacks { tag -> if (tag == id("candles")) listOf(id("red_candle"), id("blue_candle")) else listOf() }
        assertEquals(listOf(json("""{"type": "vibrancy:subtle", "color": [1, 0, 0], "brightness": 1.0}""")), stacks[id("red_candle")])
        assertEquals(listOf(json("""{"type": "vibrancy:subtle", "color": [0, 0, 1], "brightness": 1.0}""")), stacks[id("blue_candle")])

        assertEquals(setOf(id("red_candle"), id("blue_candle")), files.stacks { listOf() }.keys, "tags that aren't loaded yet do nothing")
    }

    @Test
    fun `old values are limited to what the renderer can do`() {
        val converted = LegacyBlockLight.convert(json("""{
            "type": "vibrancy:raytraced_point",
            "radius": {"default": 40, "entries": [{"matches": {"lit": "true"}, "value": 3}]},
            "offset": [0.5, 1.5, -1],
            "brightness": 3
        }"""))

        assertEquals(json("""{
            "type": "vibrancy:raytraced",
            "radius": {"default": 16.0, "entries": [{"matches": {"lit": "true"}, "value": 3.0}]},
            "offset": [0.5, 1.0, 0.0],
            "brightness": 3
        }"""), converted)
    }

    @Test
    fun `everything that comes with the mod loads`() {
        BlockLightInfoLoader.onResourceManagerReload(manager(resources))
        val lights = BlockLightType.Raytraced.registry.keys.map { it.block }.toSet() + BlockLightType.Subtle.registry.keys.map { it.block }
        val expected = names(resources.resolve("assets/minecraft/rtx/block_light"))

        assertEquals(setOf<String>(), expected - lights.map { BuiltInRegistries.BLOCK.getKey(it).path }.toSet())
        assertNotNull(subtle(Blocks.CRYING_OBSIDIAN))
        assertNotNull(subtle(Blocks.AMETHYST_CLUSTER))
        assertNotNull(subtle(Blocks.ENCHANTING_TABLE))

        val candles = BuiltInRegistries.BLOCK.filter { BuiltInRegistries.BLOCK.getKey(it).path.endsWith("candle") }
        assertEquals(17, candles.size)
        candles.forEach { assertEquals(0.2f, BlockLightType.Subtle.registry[it.defaultBlockState().setValue(BlockStateProperties.LIT, true)]?.flicker, it.toString()) }
    }

    @Test
    fun `the glowing ores pack loads on top`() {
        BlockLightInfoLoader.onResourceManagerReload(manager(resources, Path.of("resource_packs/glowing_ores")))
        names(Path.of("resource_packs/glowing_ores/assets/minecraft/rtx/block_lights/by_block")).forEach {
            assertNotNull(subtle(BuiltInRegistries.BLOCK.getValue(id(it))), it)
        }
    }

    @Test
    fun `overlay textures belong to textures of the game`() {
        val unknown = listOf("material", "transmission").flatMap { type ->
            names(resources.resolve("assets/minecraft/textures/rtx/$type/block"), "png")
                .filter { Blocks::class.java.getResource("/assets/minecraft/textures/block/$it.png") == null }
        }

        assertEquals(listOf<String>(), unknown)
    }

    private val resources = Path.of("src/main/resources")

    private fun names(directory: Path, extension: String = "json") = Files.list(directory).use { files ->
        files.toList().filter { it.extension == extension }.map { it.nameWithoutExtension }.toSet()
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun loadRegistries() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
        }
    }
}
