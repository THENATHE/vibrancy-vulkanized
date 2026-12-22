package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.typho.vibrancy.util.JsonInheritance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JsonInheritanceTest {
    private final Map<Identifier, List<JsonObject>> stacks = new LinkedHashMap<>();
    private final List<Identifier> errors = new ArrayList<>();

    private static Identifier id(String name) {
        return Identifier.withDefaultNamespace(name);
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private void add(String name, String... stack) {
        stacks.put(id(name), List.of(stack).stream().map(JsonInheritanceTest::json).toList());
    }

    private Map<Identifier, JsonObject> resolve() {
        return JsonInheritance.resolve(stacks, (id, _) -> errors.add(id));
    }

    @Test
    @DisplayName("a child overrides its parent")
    void aChildOverridesItsParent() {
        add("child", """
                {"parent": "parent", "radius": 4}""");
        add("parent", """
                {"radius": 16, "brightness": 0.5}""");
        var resolved = resolve();

        assertEquals(json("""
                {"radius": 4, "brightness": 0.5}"""), resolved.get(id("child")));
        assertEquals(json("""
                {"radius": 16, "brightness": 0.5}"""), resolved.get(id("parent")));
    }

    @Test
    @DisplayName("a value can replace an object and the other way round")
    void valuesAndObjectsReplaceEachOther() {
        add("a", """
                {"parent": "b", "radius": {"default": 1}, "offset": 2}""");
        add("b", """
                {"radius": 16, "offset": {"default": 3}}""");

        assertEquals(json("""
                {"radius": {"default": 1}, "offset": 2}"""), resolve().get(id("a")));
    }

    @Test
    @DisplayName("packs on top win")
    void packsOnTopWin() {
        add("a", """
                {"radius": 16, "color": 1}""", """
                {"radius": 8}""");

        assertEquals(json("""
                {"radius": 8, "color": 1}"""), resolve().get(id("a")));
    }

    @Test
    @DisplayName("one bad file does not affect others")
    void oneBadFileDoesNotAffectOthers() {
        add("missing", """
                {"parent": "nowhere"}""");
        add("loop", """
                {"parent": "loop"}""");
        add("fine", """
                {"radius": 1}""");
        var resolved = resolve();

        assertEquals(List.of(id("missing"), id("loop")), errors);
        assertEquals(Set.of(id("fine")), resolved.keySet());
    }
}
