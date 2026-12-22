package com.thenathe.vibrancyvulkanized.resources;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.List;
import net.typho.vibrancy.storage.RaytracedLight;

/** Turns a block light written for 4.3.8 into the format of v6. */
public final class LegacyBlockLight {
    private static final String RAYTRACED = "vibrancy:raytraced";
    private static final String SUBTLE = "vibrancy:subtle";

    /** Fields of subtle lights that this renderer has no use for. */
    private static final List<String> UNUSED_BY_SUBTLE = List.of("shape", "offset");

    private LegacyBlockLight() {
    }

    public static JsonObject convert(JsonObject legacy) {
        JsonObject json = legacy.deepCopy();

        // 4.3.8 had no parents and would not have looked at one
        json.remove("parent");

        JsonElement type = json.get("type");

        switch (type == null ? "" : type.getAsString()) {
            case "vibrancy:raytraced_point", RAYTRACED -> {
                json.addProperty("type", RAYTRACED);
                limit(json, "radius", 0f, RaytracedLight.MAX_LIGHT_RADIUS);
                limit(json, "offset", 0f, 1f);
            }
            case SUBTLE -> {
                UNUSED_BY_SUBTLE.forEach(json::remove);
                limit(json, "brightness", 0f, 1f);
                limit(json, "flicker", 0f, 1f);
            }
            default -> {
            }
        }

        return json;
    }

    /** 4.3.8 accepted any number. Applies to a plain value as well as to one that depends on the block state. */
    private static void limit(JsonObject json, String field, float min, float max) {
        JsonElement value = json.get(field);

        if (value == null) {
            return;
        }

        if (!(value instanceof JsonObject byState)) {
            json.add(field, limited(value, min, max));
            return;
        }

        limitValue(byState, "default", min, max);

        if (byState.get("entries") instanceof JsonArray entries) {
            for (JsonElement entry : entries) {
                if (entry instanceof JsonObject object) {
                    limitValue(object, "value", min, max);
                }
            }
        }
    }

    private static void limitValue(JsonObject json, String field, float min, float max) {
        JsonElement value = json.get(field);

        if (value != null) {
            json.add(field, limited(value, min, max));
        }
    }

    private static JsonElement limited(JsonElement value, float min, float max) {
        if (value instanceof JsonPrimitive primitive && primitive.isNumber()) {
            return new JsonPrimitive(Math.clamp(primitive.getAsFloat(), min, max));
        }

        if (value instanceof JsonArray array) {
            var result = new JsonArray();
            array.forEach(element -> result.add(limited(element, min, max)));
            return result;
        }

        return value;
    }
}
