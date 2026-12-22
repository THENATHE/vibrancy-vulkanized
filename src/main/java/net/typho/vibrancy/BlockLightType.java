package net.typho.vibrancy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ARGB;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.typho.vibrancy.storage.RaytracedLight;
import net.typho.vibrancy.util.StateFunction;
import org.joml.Vector3f;
import org.joml.Vector3fc;

public interface BlockLightType {
    Codec<Integer> intColorCodec = Codec.either(ExtraCodecs.STRING_RGB_COLOR, ExtraCodecs.RGB_COLOR_CODEC).xmap(Either::unwrap, Either::left);

    Codec<Vector3f> colorCodec = intColorCodec.xmap(ARGB::vector3fFromRGB24, color -> ARGB.colorFromFloat(0f, color.x, color.y, color.z));

    void beginLoading();

    /** Removes the fields it knows from {@code json}. */
    void load(Identifier id, JsonObject json);

    void finishLoading();

    private static <T> StateFunction<T> takeField(JsonObject json, String field, Codec<T> codec, StateDefinition<Block, BlockState> states, T defaultValue) {
        JsonElement value = json.remove(field);
        return value == null ? new StateFunction<>(defaultValue) : decode(value, codec, states);
    }

    private static <T> StateFunction<T> takeColor(JsonObject json, Identifier id, Codec<T> codec, StateDefinition<Block, BlockState> states) {
        JsonElement value = json.remove("color");

        if (value == null) {
            throw new NullPointerException("Block light " + id + " does not specify a color");
        }

        return decode(value, codec, states);
    }

    private static <T> StateFunction<T> decode(JsonElement value, Codec<T> codec, StateDefinition<Block, BlockState> states) {
        return StateFunction.codec(codec, states).decode(JsonOps.INSTANCE, value).getOrThrow(IllegalStateException::new).getFirst();
    }

    final class Raytraced implements BlockLightType {
        public static final Raytraced INSTANCE = new Raytraced();

        public static final Identifier id = Identifier.fromNamespaceAndPath(Vibrancy.MOD_ID, "raytraced");
        private static final Codec<Float> radiusCodec = Codec.floatRange(0f, RaytracedLight.MAX_LIGHT_RADIUS);
        private static final Codec<Vector3fc> offsetCodec = ExtraCodecs.VECTOR3F.validate(offset -> {
            if (isFraction(offset.x()) && isFraction(offset.y()) && isFraction(offset.z())) {
                return DataResult.success(offset);
            }

            return DataResult.error(() -> "Offset must be in range [0, 1], got " + offset);
        });

        private static Map<BlockState, Info> loading = new IdentityHashMap<>();
        // replaced as a whole, chunk builder threads read it at any time
        public static volatile Map<BlockState, Info> registry = Collections.emptyMap();

        private Raytraced() {
        }

        private static boolean isFraction(float value) {
            return value >= 0f && value <= 1f;
        }

        @Override
        public void beginLoading() {
            loading = new IdentityHashMap<>();
        }

        @Override
        public void finishLoading() {
            registry = loading;
        }

        @Override
        public void load(Identifier id, JsonObject json) {
            var key = ResourceKey.create(Registries.BLOCK, id);
            BuiltInRegistries.BLOCK.get(key).ifPresent(block -> {
                var states = block.value().getStateDefinition();
                var color = takeColor(json, id, colorCodec, states);
                var brightness = takeField(json, "brightness", Codec.FLOAT, states, 1f);
                var radius = takeField(json, "radius", radiusCodec, states, 16f);
                var enabled = takeField(json, "enabled", Codec.BOOL, states, true);
                var offset = takeField(json, "offset", offsetCodec, states, new Vector3f(0.5f));
                var flicker = takeField(json, "flicker", Codec.FLOAT, states, 0f);

                for (BlockState state : states.getPossibleStates()) {
                    if (enabled.invoke(state)) {
                        loading.put(state, new Info(
                                color.invoke(state).mul(brightness.invoke(state), new Vector3f()),
                                radius.invoke(state),
                                offset.invoke(state),
                                flicker.invoke(state)
                        ));
                    }
                }
            });
        }

        /** {@code flicker} is how much the brightness changes over time, as a fraction of it. */
        public record Info(Vector3fc color, float radius, Vector3fc offset, float flicker) {
        }
    }

    final class Subtle implements BlockLightType {
        public static final Subtle INSTANCE = new Subtle();

        public static final Identifier id = Identifier.fromNamespaceAndPath(Vibrancy.MOD_ID, "subtle");
        private static final Codec<Float> fractionCodec = Codec.floatRange(0f, 1f);

        private static Map<BlockState, Info> loading = new IdentityHashMap<>();
        // replaced as a whole, chunk builder threads read it at any time
        public static volatile Map<BlockState, Info> registry = Collections.emptyMap();

        private Subtle() {
        }

        @Override
        public void beginLoading() {
            loading = new IdentityHashMap<>();
        }

        @Override
        public void finishLoading() {
            registry = loading;
        }

        @Override
        public void load(Identifier id, JsonObject json) {
            var key = ResourceKey.create(Registries.BLOCK, id);
            BuiltInRegistries.BLOCK.get(key).ifPresent(block -> {
                var states = block.value().getStateDefinition();
                var color = takeColor(json, id, intColorCodec, states);
                var brightness = takeField(json, "brightness", fractionCodec, states, 1f);
                var enabled = takeField(json, "enabled", Codec.BOOL, states, true);
                var flicker = takeField(json, "flicker", fractionCodec, states, 0f);

                for (BlockState state : states.getPossibleStates()) {
                    if (enabled.invoke(state)) {
                        loading.put(state, new Info(ARGB.multiply(color.invoke(state), ARGB.gray(brightness.invoke(state))), flicker.invoke(state)));
                    }
                }
            });
        }

        /** {@code flicker} is how much the brightness changes over time, as a fraction of it. */
        public record Info(int color, float flicker) {
        }
    }
}
