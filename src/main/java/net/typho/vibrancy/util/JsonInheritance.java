package net.typho.vibrancy.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.resources.Identifier;

/** Resource files that can be spread over several packs and build on a parent. */
public final class JsonInheritance {
    private final Map<Identifier, List<JsonObject>> stacks;
    private final Map<Identifier, JsonObject> resolved = new LinkedHashMap<>();
    private final Set<Identifier> resolving = new HashSet<>();

    private JsonInheritance(Map<Identifier, List<JsonObject>> stacks) {
        this.stacks = stacks;
    }

    /** Values from {@code other} replace those in {@code json}, objects are merged. */
    public static void mergeInto(JsonObject json, JsonObject other) {
        other.asMap().forEach((key, value) -> {
            if (value instanceof JsonObject object && json.get(key) instanceof JsonObject current) {
                mergeInto(current, object);
            } else {
                json.add(key, value.deepCopy());
            }
        });
    }

    /**
     * Combines the files each entry consists of, one per resource pack with the topmost pack last. A file with a parent
     * starts out as that parent and overrides parts of it. Entries that can't be resolved are passed to {@code onError}
     * instead.
     */
    public static Map<Identifier, JsonObject> resolve(Map<Identifier, List<JsonObject>> stacks, BiConsumer<Identifier, Exception> onError) {
        var inheritance = new JsonInheritance(stacks);

        for (Identifier id : stacks.keySet()) {
            try {
                inheritance.resolve(id);
            } catch (Exception e) {
                onError.accept(id, e);
            }
        }

        return inheritance.resolved;
    }

    private JsonObject resolve(Identifier id) {
        JsonObject known = resolved.get(id);

        if (known != null) {
            return known;
        }

        List<JsonObject> stack = stacks.get(id);

        if (stack == null) {
            throw new NoSuchElementException(id + " does not exist");
        }

        if (!resolving.add(id)) {
            throw new IllegalStateException(id + " is its own parent");
        }

        try {
            var result = new JsonObject();

            for (JsonObject json : stack) {
                JsonElement parent = json.get("parent");

                if (parent != null) {
                    mergeInto(result, resolve(Identifier.parse(parent.getAsString())));
                }

                mergeInto(result, json);
            }

            result.remove("parent");
            resolved.put(id, result);
            return result;
        } finally {
            resolving.remove(id);
        }
    }
}
