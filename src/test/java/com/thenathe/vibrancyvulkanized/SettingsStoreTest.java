package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.thenathe.vibrancyvulkanized.config.BooleanSetting;
import com.thenathe.vibrancyvulkanized.config.ChoiceSetting;
import com.thenathe.vibrancyvulkanized.config.FactorSetting;
import com.thenathe.vibrancyvulkanized.config.IntSetting;
import com.thenathe.vibrancyvulkanized.config.SettingCategory;
import com.thenathe.vibrancyvulkanized.config.SettingReload;
import com.thenathe.vibrancyvulkanized.config.SettingsDraft;
import com.thenathe.vibrancyvulkanized.config.SettingsStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettingsStoreTest {
    enum Shape { ROUND, SQUARE }

    private static final class Fields {
        private boolean enabled = true;
        private int count = 400;
        private float strength = 1f;
        private Shape shape = Shape.ROUND;
    }

    @TempDir
    Path folder;

    private final Fields fields = new Fields();
    private final BooleanSetting enabled = new BooleanSetting("a.enabled", SettingCategory.GENERAL,
            () -> fields.enabled, value -> fields.enabled = value);
    private final IntSetting count = new IntSetting("a.count", SettingCategory.GENERAL, 25, 1000, 25,
            () -> fields.count, value -> fields.count = value);
    private final FactorSetting strength = new FactorSetting("a.strength", SettingCategory.GENERAL, 0f, 2f,
            () -> fields.strength, value -> fields.strength = value);
    private final ChoiceSetting<Shape> shape = ChoiceSetting.ofEnum("a.shape", SettingCategory.GENERAL, Shape.class,
            () -> fields.shape, value -> fields.shape = value);
    private Path file;

    @BeforeEach
    void setUp() {
        file = folder.resolve("config").resolve("test.json");
        enabled.withReload(SettingReload.RESOURCES);
        count.withLowEndDefault(200);
        strength.withReload(SettingReload.CHUNKS);
    }

    private SettingsStore store() {
        var store = new SettingsStore(file, List.of(enabled, count, strength, shape));
        store.load();
        return store;
    }

    private void write(String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private JsonObject saved() throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    @Test
    @DisplayName("without a file everything is at its default and nothing is written")
    void nothingIsWrittenWithoutAChange() {
        store();
        assertEquals(400, fields.count);
        assertFalse(Files.exists(file));
    }

    @Test
    @DisplayName("chosen values come back")
    void chosenValuesComeBack() {
        var draft = new SettingsDraft(store());
        draft.set(enabled, false);
        draft.set(count, 100);
        draft.set(strength, 0.35f);
        draft.set(shape, Shape.SQUARE);
        assertEquals(400, fields.count, "nothing changes before it is confirmed");
        draft.commit();
        assertEquals(100, fields.count);

        fields.enabled = true;
        fields.count = 1;
        fields.strength = 0f;
        fields.shape = Shape.ROUND;
        store();
        assertEquals(List.of(false, 100, 0.35f, Shape.SQUARE), List.of(fields.enabled, fields.count, fields.strength, fields.shape));
    }

    @Test
    @DisplayName("only chosen values are written")
    void onlyChosenValuesAreWritten() throws IOException {
        var draft = new SettingsDraft(store());
        draft.set(count, 100);
        draft.commit();
        assertEquals(Set.of("a.count"), saved().keySet());

        draft.reset(count);
        draft.commit();
        assertEquals(400, fields.count);
        assertTrue(saved().isEmpty());
    }

    @Test
    @DisplayName("unknown keys and unusable values are kept")
    void unknownKeysAndUnusableValuesAreKept() throws IOException {
        write("""
                {"other.version": [1, 2], "a.count": "many", "a.shape": "hexagon", "a.strength": 0.5}""");
        var store = store();
        assertEquals(400, fields.count);
        assertEquals(Shape.ROUND, fields.shape);
        assertEquals(0.5f, fields.strength);

        var draft = new SettingsDraft(store);
        draft.set(shape, Shape.SQUARE);
        draft.commit();
        assertEquals(JsonParser.parseString("""
                {"other.version": [1, 2], "a.count": "many", "a.shape": "square", "a.strength": 0.5}"""), saved());
    }

    @Test
    @DisplayName("numbers out of range are limited but not rewritten")
    void numbersOutOfRangeAreLimited() throws IOException {
        write("""
                {"a.count": 5000, "a.strength": -3}""");
        store();
        assertEquals(1000, fields.count);
        assertEquals(0f, fields.strength);
        assertEquals(5000, saved().get("a.count").getAsInt());
    }

    @Test
    @DisplayName("a broken file is kept under another name")
    void aBrokenFileIsKept() throws IOException {
        String broken = "{\"a.count\": 100, ";

        for (int attempt = 1; attempt <= 2; attempt++) {
            Path backup = file.resolveSibling("test.json.broken-" + attempt);
            write(broken);
            var store = store();
            assertEquals(400, fields.count);
            assertFalse(Files.exists(backup), "nothing is touched before saving");

            var draft = new SettingsDraft(store);
            draft.set(count, 50);
            draft.commit();
            assertEquals(broken, Files.readString(backup));
            assertEquals(50, saved().get("a.count").getAsInt());
            draft.reset(count);
            draft.commit();
        }
    }

    @Test
    @DisplayName("slow devices only change what wasn't chosen")
    void slowDevicesOnlyChangeDefaults() {
        var store = store();
        store.setLowEnd(true);
        assertEquals(200, fields.count);
        assertEquals(1f, fields.strength);
        assertTrue(new SettingsDraft(store).isDefault(count));

        var draft = new SettingsDraft(store);
        draft.set(count, 400);
        draft.commit();
        assertEquals(400, fields.count);
    }

    @Test
    @DisplayName("a commit tells what has to be loaded again")
    void aCommitTellsWhatToReload() {
        var draft = new SettingsDraft(store());
        draft.set(count, 100);
        assertEquals(SettingReload.NONE, draft.commit());
        draft.set(strength, 0.5f);
        assertEquals(SettingReload.CHUNKS, draft.commit());
        draft.set(strength, 1f);
        draft.set(enabled, false);
        assertEquals(SettingReload.RESOURCES, draft.commit());
        draft.set(enabled, true);
        draft.set(enabled, false);
        assertEquals(SettingReload.NONE, draft.commit());
    }

    @Test
    @DisplayName("slider steps match values")
    void sliderStepsMatchValues() {
        assertEquals(39, count.getSteps());
        assertEquals(1000, count.atStep(39));
        assertEquals(40, strength.getSteps());

        for (int step = 0; step <= strength.getSteps(); step++) {
            assertEquals(step, strength.toStep(strength.atStep(step)));
        }
    }
}
