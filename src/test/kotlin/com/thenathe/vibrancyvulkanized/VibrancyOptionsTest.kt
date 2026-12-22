package com.thenathe.vibrancyvulkanized

import com.google.gson.JsonParser
import com.mojang.renderpearl.api.device.DeviceFeatures
import com.mojang.renderpearl.api.device.DeviceInfo
import com.mojang.renderpearl.api.device.DeviceLimits
import com.mojang.renderpearl.api.device.DeviceType
import com.mojang.renderpearl.api.device.HintsAndWorkarounds
import com.thenathe.vibrancyvulkanized.config.ChoiceSetting
import com.thenathe.vibrancyvulkanized.config.DeviceTier
import com.thenathe.vibrancyvulkanized.config.NumberSetting
import com.thenathe.vibrancyvulkanized.config.Setting
import com.thenathe.vibrancyvulkanized.config.SettingCategory
import com.thenathe.vibrancyvulkanized.config.VibrancyOptions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VibrancyOptionsTest {
    private val texts = javaClass.getResourceAsStream("/assets/vibrancy/lang/en_us.json")!!
        .use { JsonParser.parseReader(it.reader()).asJsonObject.keySet() }

    @Test
    fun `ids are unique`() {
        assertEquals(VibrancyOptions.all.size, VibrancyOptions.all.map { it.id }.toSet().size)
    }

    @Test
    fun `everything has a text`() {
        val missing = mutableListOf<String>()

        fun need(key: String) {
            if (Setting.KEY_PREFIX + key !in texts) {
                missing.add(key)
            }
        }

        SettingCategory.entries.forEach { need(it.key) }

        for (setting in VibrancyOptions.all) {
            need(setting.id)
            need(setting.section)

            if (setting is ChoiceSetting<*> && setting.default is Enum<*>) {
                setting.values.forEach { need("${setting.id}.${(it as Enum<*>).name.lowercase()}") }
            }
        }

        assertEquals(listOf<String>(), missing)
    }

    @Test
    fun `defaults can be written and read`() {
        fun <T : Any> check(setting: Setting<T>) {
            for (value in listOfNotNull(setting.default, setting.lowEndDefault)) {
                assertEquals(value, setting.parse(setting.toJson(value)), setting.id)

                if (setting is NumberSetting<*>) {
                    @Suppress("UNCHECKED_CAST")
                    val number = setting as NumberSetting<Number>
                    assertEquals(value, number.atStep(number.toStep(value as Number)), "${setting.id} has a default between two steps")
                }
            }
        }

        VibrancyOptions.all.forEach { check(it) }
    }

    @Test
    fun `what the user asked to be off is off`() {
        assertFalse(VibrancyOptions.all.single { it.id == "rayTracing.enabled" }.default as Boolean)
        assertFalse(VibrancyOptions.all.single { it.id == "fauxPbr.enabled" }.default as Boolean)
        assertFalse(VibrancyOptions.all.single { it.id == "rakingLight.enabled" }.default as Boolean)
        assertEquals(VanillaLightMode.UNCHANGED, VibrancyOptions.all.single { it.id == "appearance.vanillaLight" }.default)
        assertNotNull(VibrancyOptions.all.single { it.id == "rayTracing.entityShadowMethod" }.unavailableReason())
    }

    @Test
    fun `slow devices are recognised by what they report`() {
        assertFalse(DeviceTier.isLowEnd(device("Vulkan", DeviceType.DISCRETE)))
        assertTrue(DeviceTier.isLowEnd(device("Vulkan", DeviceType.INTEGRATED)))
        assertTrue(DeviceTier.isLowEnd(device("Vulkan", DeviceType.CPU)))
        assertTrue(DeviceTier.isLowEnd(device("Vulkan", DeviceType.DISCRETE, textureSize = 8192)))
        assertTrue(DeviceTier.isLowEnd(device("OpenGL", DeviceType.OTHER, indirect = false)))
        // a guess from the device's name, which must not matter
        assertFalse(DeviceTier.isLowEnd(device("OpenGL", DeviceType.INTEGRATED)))
    }

    private fun device(backend: String, type: DeviceType, textureSize: Int = 16384, indirect: Boolean = true) = DeviceInfo(
        "Intel", "Intel", "", true, backend, 1f,
        DeviceLimits(16, 4, textureSize, Long.MAX_VALUE, 0, 0, 0),
        DeviceFeatures(false, true, true, false, true, indirect, indirect, true, true),
        setOf(),
        HintsAndWorkarounds(false, false, false, false),
        type
    )
}
