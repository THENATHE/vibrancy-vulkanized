package com.thenathe.vibrancyvulkanized

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.thenathe.vibrancyvulkanized.config.BooleanSetting
import com.thenathe.vibrancyvulkanized.config.ChoiceSetting
import com.thenathe.vibrancyvulkanized.config.FactorSetting
import com.thenathe.vibrancyvulkanized.config.IntSetting
import com.thenathe.vibrancyvulkanized.config.SettingCategory
import com.thenathe.vibrancyvulkanized.config.SettingReload
import com.thenathe.vibrancyvulkanized.config.SettingsDraft
import com.thenathe.vibrancyvulkanized.config.SettingsStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SettingsStoreTest {
    enum class Shape { ROUND, SQUARE }

    private class Fields {
        var enabled = true
        var count = 400
        var strength = 1f
        var shape = Shape.ROUND
    }

    @TempDir
    lateinit var folder: Path

    private val fields = Fields()
    private val enabled = BooleanSetting("a.enabled", SettingCategory.GENERAL, fields::enabled, reload = SettingReload.RESOURCES)
    private val count = IntSetting("a.count", SettingCategory.GENERAL, fields::count, 25..1000, 25, lowEndDefault = 200)
    private val strength = FactorSetting("a.strength", SettingCategory.GENERAL, fields::strength, 0f..2f, reload = SettingReload.CHUNKS)
    private val shape = ChoiceSetting.ofEnum("a.shape", SettingCategory.GENERAL, fields::shape)
    private val file get() = folder.resolve("config").resolve("test.json")

    private fun store() = SettingsStore(file, listOf(enabled, count, strength, shape)).also { it.load() }

    private fun write(text: String) {
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun saved(): JsonObject = JsonParser.parseString(Files.readString(file)).asJsonObject

    @Test
    fun `without a file everything is at its default and nothing is written`() {
        store()
        assertEquals(400, fields.count)
        assertFalse(Files.exists(file))
    }

    @Test
    fun `chosen values come back`() {
        val draft = SettingsDraft(store())
        draft[enabled] = false
        draft[count] = 100
        draft[strength] = 0.35f
        draft[shape] = Shape.SQUARE
        assertEquals(400, fields.count, "nothing changes before it is confirmed")
        draft.commit()
        assertEquals(100, fields.count)

        fields.enabled = true
        fields.count = 1
        fields.strength = 0f
        fields.shape = Shape.ROUND
        store()
        assertEquals(listOf(false, 100, 0.35f, Shape.SQUARE), listOf(fields.enabled, fields.count, fields.strength, fields.shape))
    }

    @Test
    fun `only chosen values are written`() {
        val draft = SettingsDraft(store())
        draft[count] = 100
        draft.commit()
        assertEquals(setOf("a.count"), saved().keySet())

        draft.reset(count)
        draft.commit()
        assertEquals(400, fields.count)
        assertTrue(saved().isEmpty)
    }

    @Test
    fun `unknown keys and unusable values are kept`() {
        write("""{"other.version": [1, 2], "a.count": "many", "a.shape": "hexagon", "a.strength": 0.5}""")
        val store = store()
        assertEquals(400, fields.count)
        assertEquals(Shape.ROUND, fields.shape)
        assertEquals(0.5f, fields.strength)

        val draft = SettingsDraft(store)
        draft[shape] = Shape.SQUARE
        draft.commit()
        assertEquals(JsonParser.parseString("""{"other.version": [1, 2], "a.count": "many", "a.shape": "square", "a.strength": 0.5}"""), saved())
    }

    @Test
    fun `numbers out of range are limited but not rewritten`() {
        write("""{"a.count": 5000, "a.strength": -3}""")
        store()
        assertEquals(1000, fields.count)
        assertEquals(0f, fields.strength)
        assertEquals(5000, saved().get("a.count").asInt)
    }

    @Test
    fun `a broken file is kept under another name`() {
        for (attempt in 1..2) {
            write("""{"a.count": 100, """)
            val store = store()
            assertEquals(400, fields.count)
            assertFalse(Files.exists(file.resolveSibling("test.json.broken-$attempt")), "nothing is touched before saving")

            val draft = SettingsDraft(store)
            draft[count] = 50
            draft.commit()
            assertEquals("""{"a.count": 100, """, Files.readString(file.resolveSibling("test.json.broken-$attempt")))
            assertEquals(50, saved().get("a.count").asInt)
            draft.reset(count)
            draft.commit()
        }
    }

    @Test
    fun `slow devices only change what wasn't chosen`() {
        val store = store()
        store.isLowEnd = true
        assertEquals(200, fields.count)
        assertEquals(1f, fields.strength)
        assertTrue(SettingsDraft(store).isDefault(count))

        val draft = SettingsDraft(store)
        draft[count] = 400
        draft.commit()
        assertEquals(400, fields.count)
    }

    @Test
    fun `a commit tells what has to be loaded again`() {
        val store = store()
        val draft = SettingsDraft(store)
        draft[count] = 100
        assertEquals(SettingReload.NONE, draft.commit())
        draft[strength] = 0.5f
        assertEquals(SettingReload.CHUNKS, draft.commit())
        draft[strength] = 1f
        draft[enabled] = false
        assertEquals(SettingReload.RESOURCES, draft.commit())
        draft[enabled] = true
        draft[enabled] = false
        assertEquals(SettingReload.NONE, draft.commit())
    }

    @Test
    fun `slider steps match values`() {
        assertEquals(39, count.steps)
        assertEquals(1000, count.atStep(39))
        assertEquals(40, strength.steps)

        for (step in 0..strength.steps) {
            assertEquals(step, strength.toStep(strength.atStep(step)))
        }
    }
}
