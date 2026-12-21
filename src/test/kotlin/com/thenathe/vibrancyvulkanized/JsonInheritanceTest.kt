package com.thenathe.vibrancyvulkanized

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.resources.Identifier
import net.typho.vibrancy.util.JsonInheritance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class JsonInheritanceTest {
    private fun id(name: String) = Identifier.withDefaultNamespace(name)

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

    private fun resolve(vararg files: Pair<String, List<String>>, errors: MutableList<Identifier> = mutableListOf()) =
        JsonInheritance.resolve(files.associate { (name, stack) -> id(name) to stack.map(::json) }) { id, _ -> errors.add(id) }

    @Test
    fun `a child overrides its parent`() {
        val resolved = resolve(
            "child" to listOf("""{"parent": "parent", "radius": 4}"""),
            "parent" to listOf("""{"radius": 16, "brightness": 0.5}""")
        )

        assertEquals(json("""{"radius": 4, "brightness": 0.5}"""), resolved[id("child")])
        assertEquals(json("""{"radius": 16, "brightness": 0.5}"""), resolved[id("parent")])
    }

    @Test
    fun `a value can replace an object and the other way round`() {
        val resolved = resolve(
            "a" to listOf("""{"parent": "b", "radius": {"default": 1}, "offset": 2}"""),
            "b" to listOf("""{"radius": 16, "offset": {"default": 3}}""")
        )

        assertEquals(json("""{"radius": {"default": 1}, "offset": 2}"""), resolved[id("a")])
    }

    @Test
    fun `packs on top win`() {
        assertEquals(json("""{"radius": 8, "color": 1}"""), resolve("a" to listOf("""{"radius": 16, "color": 1}""", """{"radius": 8}"""))[id("a")])
    }

    @Test
    fun `one bad file does not affect others`() {
        val errors = mutableListOf<Identifier>()
        val resolved = resolve(
            "missing" to listOf("""{"parent": "nowhere"}"""),
            "loop" to listOf("""{"parent": "loop"}"""),
            "fine" to listOf("""{"radius": 1}"""),
            errors = errors
        )

        assertEquals(listOf(id("missing"), id("loop")), errors)
        assertEquals(setOf(id("fine")), resolved.keys)
    }
}
