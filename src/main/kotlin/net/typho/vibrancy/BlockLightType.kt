package net.typho.vibrancy

import com.google.gson.JsonObject
import com.mojang.datafixers.util.Either
import com.mojang.serialization.Codec
import com.mojang.serialization.DataResult
import com.mojang.serialization.JsonOps
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.util.ARGB
import net.minecraft.util.ExtraCodecs
import net.minecraft.world.level.block.state.BlockState
import net.typho.vibrancy.storage.RaytracedLight
import net.typho.vibrancy.util.StateFunction
import org.joml.Vector3f
import org.joml.Vector3fc
import java.util.IdentityHashMap

interface BlockLightType {
    fun beginLoading()

    /** Removes the fields it knows from [json]. */
    fun load(id: Identifier, json: JsonObject)

    fun finishLoading()

    companion object {
        @JvmField
        val intColorCodec = Codec.either(
            ExtraCodecs.STRING_RGB_COLOR,
            ExtraCodecs.RGB_COLOR_CODEC
        ).xmap(
            { it.map({ it }, { it }) },
            { Either.left(it) }
        )

        @JvmField
        val colorCodec = intColorCodec.xmap(
            { ARGB.vector3fFromRGB24(it) },
            { ARGB.colorFromFloat(0f, it.x, it.y, it.z) }
        )
    }

    object Raytraced : BlockLightType {
        @JvmField
        val id: Identifier = Identifier.fromNamespaceAndPath(Vibrancy.MOD_ID, "raytraced")
        private var loading = mutableMapOf<BlockState, Info>()
        // replaced as a whole, chunk builder threads read it at any time
        @JvmField
        @Volatile
        var registry: Map<BlockState, Info> = mapOf()

        override fun beginLoading() {
            loading = IdentityHashMap()
        }

        override fun finishLoading() {
            registry = loading
        }

        override fun load(id: Identifier, json: JsonObject) {
            val key = ResourceKey.create(Registries.BLOCK, id)
            BuiltInRegistries.BLOCK.get(key).ifPresent { block ->
                val colorCodec = StateFunction.codec(colorCodec, block.value().stateDefinition)
                val floatCodec = StateFunction.codec(Codec.FLOAT, block.value().stateDefinition)
                val radiusCodec = StateFunction.codec(Codec.floatRange(0f, RaytracedLight.MAX_LIGHT_RADIUS.toFloat()), block.value().stateDefinition)
                val booleanCodec = StateFunction.codec(Codec.BOOL, block.value().stateDefinition)
                val offsetCodec = StateFunction.codec(ExtraCodecs.VECTOR3F.validate {
                    if (it.x() !in 0f..1f || it.y() !in 0f..1f || it.z() !in 0f..1f) {
                        DataResult.error { "Offset must be in range [0, 1], got $it" }
                    } else {
                        DataResult.success(it)
                    }
                }, block.value().stateDefinition)

                val color = colorCodec.decode(JsonOps.INSTANCE, json.remove("color") ?: throw NullPointerException("Block light $id does not specify a color")).getOrThrow(::IllegalStateException).first
                val brightness = json.remove("brightness")?.let { floatCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(1f)
                val radius = json.remove("radius")?.let { radiusCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(16f)
                val enabled = json.remove("enabled")?.let { booleanCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(true)
                val offset = json.remove("offset")?.let { offsetCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(Vector3f(0.5f))
                val flicker = json.remove("flicker")?.let { floatCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(0f)

                for (state in block.value().stateDefinition.possibleStates) {
                    if (enabled(state)) {
                        loading[state] = Info(
                            color(state).mul(brightness(state), Vector3f()),
                            radius(state),
                            offset(state),
                            flicker(state)
                        )
                    }
                }
            }
        }

        data class Info(
            @JvmField
            val color: Vector3fc,
            @JvmField
            val radius: Float,
            @JvmField
            val offset: Vector3fc,
            /** How much the brightness changes over time, as a fraction of it. */
            @JvmField
            val flicker: Float
        )
    }

    object Subtle : BlockLightType {
        @JvmField
        val id: Identifier = Identifier.fromNamespaceAndPath(Vibrancy.MOD_ID, "subtle")
        private var loading = mutableMapOf<BlockState, Info>()
        // replaced as a whole, chunk builder threads read it at any time
        @JvmField
        @Volatile
        var registry: Map<BlockState, Info> = mapOf()

        override fun beginLoading() {
            loading = IdentityHashMap()
        }

        override fun finishLoading() {
            registry = loading
        }

        override fun load(id: Identifier, json: JsonObject) {
            val key = ResourceKey.create(Registries.BLOCK, id)
            BuiltInRegistries.BLOCK.get(key).ifPresent { block ->
                val colorCodec = StateFunction.codec(intColorCodec, block.value().stateDefinition)
                val brightnessCodec = StateFunction.codec(Codec.floatRange(0f, 1f), block.value().stateDefinition)
                val booleanCodec = StateFunction.codec(Codec.BOOL, block.value().stateDefinition)

                val color = colorCodec.decode(JsonOps.INSTANCE, json.remove("color") ?: throw NullPointerException("Block light $id does not specify a color")).getOrThrow(::IllegalStateException).first
                val brightness = json.remove("brightness")?.let { brightnessCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(1f)
                val enabled = json.remove("enabled")?.let { booleanCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(true)
                val flicker = json.remove("flicker")?.let { brightnessCodec.decode(JsonOps.INSTANCE, it).getOrThrow(::IllegalStateException).first } ?: StateFunction(0f)

                for (state in block.value().stateDefinition.possibleStates) {
                    if (enabled(state)) {
                        loading[state] = Info(ARGB.multiply(color(state), ARGB.gray(brightness(state))), flicker(state))
                    }
                }
            }
        }

        data class Info(
            @JvmField
            val color: Int,
            /** How much the brightness changes over time, as a fraction of it. */
            @JvmField
            val flicker: Float
        )
    }
}