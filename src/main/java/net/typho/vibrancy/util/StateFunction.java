package net.typho.vibrancy.util;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;

public record StateFunction<T>(List<Entry<T>> entries, T defaultValue) {
    @SafeVarargs
    public StateFunction(T defaultValue, Entry<T>... entries) {
        this(List.of(entries), defaultValue);
    }

    public T invoke(BlockState state) {
        for (Entry<T> entry : entries) {
            if (entry.test(state)) {
                return entry.value;
            }
        }

        return defaultValue;
    }

    public record Entry<T>(Map<Property<?>, Comparable<?>> map, T value) {
        public Entry(Property<?> property, Comparable<?> comparable, T value) {
            this(Map.of(property, comparable), value);
        }

        public boolean test(BlockState state) {
            for (var entry : map.entrySet()) {
                if (!state.getValue(entry.getKey()).equals(entry.getValue())) {
                    return false;
                }
            }

            return true;
        }
    }

    public static <T> Codec<StateFunction<T>> codec(Codec<T> inner, StateDefinition<?, ?> stateDefinition) {
        Codec<Property<?>> keyCodec = Codec.STRING.flatXmap(
                name -> {
                    Property<?> property = stateDefinition.getProperty(name);
                    return property == null
                            ? DataResult.error(() -> "Couldn't find property " + name + " in " + stateDefinition.getOwner())
                            : DataResult.success(property);
                },
                property -> DataResult.success(property.getName())
        );
        Codec<Map<Property<?>, Comparable<?>>> matchesCodec = Codec.dispatchedMap(keyCodec, Property::codec);
        Codec<Entry<T>> entryCodec = RecordCodecBuilder.create(instance -> instance.group(
                matchesCodec.fieldOf("matches").forGetter(Entry::map),
                inner.fieldOf("value").forGetter(Entry::value)
        ).apply(instance, (map, value) -> new Entry<>(map, value)));
        Codec<StateFunction<T>> functionCodec = RecordCodecBuilder.create(instance -> instance.group(
                entryCodec.listOf().fieldOf("entries").forGetter(StateFunction::entries),
                inner.fieldOf("default").forGetter(StateFunction::defaultValue)
        ).apply(instance, (entries, defaultValue) -> new StateFunction<>(entries, defaultValue)));

        return Codec.either(inner, functionCodec).xmap(
                either -> either.map(value -> new StateFunction<>(List.of(), value), function -> function),
                function -> function.entries.isEmpty() ? Either.left(function.defaultValue) : Either.right(function)
        );
    }
}
