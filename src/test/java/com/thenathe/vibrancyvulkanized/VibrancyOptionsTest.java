package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceLimits;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.thenathe.vibrancyvulkanized.config.ChoiceSetting;
import com.thenathe.vibrancyvulkanized.config.DeviceTier;
import com.thenathe.vibrancyvulkanized.config.NumberSetting;
import com.thenathe.vibrancyvulkanized.config.Setting;
import com.thenathe.vibrancyvulkanized.config.SettingCategory;
import com.thenathe.vibrancyvulkanized.config.VibrancyOptions;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VibrancyOptionsTest {
    @Test
    @DisplayName("ids are unique")
    void idsAreUnique() {
        assertEquals(VibrancyOptions.ALL.size(), VibrancyOptions.ALL.stream().map(Setting::getId).collect(Collectors.toSet()).size());
    }

    @Test
    @DisplayName("everything has a text")
    void everythingHasAText() throws IOException {
        var needed = new ArrayList<String>();

        for (SettingCategory category : SettingCategory.values()) {
            needed.add(category.getKey());
        }

        for (Setting<?> setting : VibrancyOptions.ALL) {
            needed.add(setting.getId());
            needed.add(setting.getSection());

            if (setting instanceof ChoiceSetting<?> choice && choice.getDefault() instanceof Enum<?>) {
                for (Object value : choice.getValues()) {
                    needed.add(setting.getId() + "." + ((Enum<?>) value).name().toLowerCase(Locale.ROOT));
                }
            }
        }

        Set<String> texts = texts();
        needed.removeIf(key -> texts.contains(Setting.KEY_PREFIX + key));
        assertEquals(List.of(), needed);
    }

    private static Set<String> texts() throws IOException {
        try (var stream = VibrancyOptionsTest.class.getResourceAsStream("/assets/vibrancy/lang/en_us.json")) {
            assertNotNull(stream);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject().keySet();
        }
    }

    @Test
    @DisplayName("defaults can be written and read")
    void defaultsCanBeWrittenAndRead() {
        VibrancyOptions.ALL.forEach(VibrancyOptionsTest::checkDefaults);
    }

    private static <T> void checkDefaults(Setting<T> setting) {
        checkValue(setting, setting.getDefault());

        if (setting.getLowEndDefault() != null) {
            checkValue(setting, setting.getLowEndDefault());
        }
    }

    private static <T> void checkValue(Setting<T> setting, T value) {
        assertEquals(value, setting.parse(setting.toJson(value)), setting.getId());

        if (setting instanceof NumberSetting<?>) {
            @SuppressWarnings("unchecked")
            var number = (NumberSetting<Number>) setting;
            assertEquals(value, number.atStep(number.toStep((Number) value)), setting.getId() + " has a default between two steps");
        }
    }

    @Test
    @DisplayName("what the user asked to be off is off")
    void whatTheUserAskedToBeOffIsOff() {
        assertFalse((Boolean) option("rayTracing.enabled").getDefault());
        assertFalse((Boolean) option("fauxPbr.enabled").getDefault());
        assertFalse((Boolean) option("rakingLight.enabled").getDefault());
        assertEquals(VanillaLightMode.UNCHANGED, option("appearance.vanillaLight").getDefault());
        assertNotNull(option("rayTracing.entityShadowMethod").unavailableReason());
    }

    private static Setting<?> option(String id) {
        var found = VibrancyOptions.ALL.stream().filter(setting -> setting.getId().equals(id)).toList();
        assertEquals(1, found.size(), id);
        return found.getFirst();
    }

    @Test
    @DisplayName("slow devices are recognised by what they report")
    void slowDevicesAreRecognised() {
        assertFalse(DeviceTier.isLowEnd(device("Vulkan", DeviceType.DISCRETE, 16384, true)));
        assertTrue(DeviceTier.isLowEnd(device("Vulkan", DeviceType.INTEGRATED, 16384, true)));
        assertTrue(DeviceTier.isLowEnd(device("Vulkan", DeviceType.CPU, 16384, true)));
        assertTrue(DeviceTier.isLowEnd(device("Vulkan", DeviceType.DISCRETE, 8192, true)));
        assertTrue(DeviceTier.isLowEnd(device("OpenGL", DeviceType.OTHER, 16384, false)));
        // a guess from the device's name, which must not matter
        assertFalse(DeviceTier.isLowEnd(device("OpenGL", DeviceType.INTEGRATED, 16384, true)));
    }

    private static DeviceInfo device(String backend, DeviceType type, int textureSize, boolean indirect) {
        return new DeviceInfo(
                "Intel", "Intel", "", true, backend, 1f,
                new DeviceLimits(16, 4, textureSize, Long.MAX_VALUE, 0, 0, 0),
                new DeviceFeatures(false, true, true, false, true, indirect, indirect, true, true),
                Set.of(),
                new HintsAndWorkarounds(false, false, false, false),
                type
        );
    }
}
