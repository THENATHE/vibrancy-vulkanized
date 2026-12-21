package net.typho.vibrancy

import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import com.mojang.serialization.Codec
import com.mojang.serialization.JsonOps
import com.mojang.serialization.codecs.RecordCodecBuilder
import net.minecraft.resources.FileToIdConverter
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.util.ExtraCodecs
import org.joml.Vector3fc

/** Reads `rtx/sky_lights`, where every file is named after the dimension it is for. */
object SkyLightInfoLoader : ResourceManagerReloadListener {
    private val LOGGER = LogUtils.getLogger()

    @JvmField
    val lister = FileToIdConverter.json("rtx/sky_lights")
    @Volatile
    var registry: Map<Identifier, Info> = mapOf()
        private set

    data class Info(
        @JvmField
        val brightness: Float,
        @JvmField
        val sunColor: Vector3fc,
        @JvmField
        val moonColor: Vector3fc
    ) {
        companion object {
            @JvmField
            val CODEC: Codec<Info> = RecordCodecBuilder.create {
                it.group(
                    Codec.FLOAT.fieldOf("brightness").forGetter { info -> info.brightness },
                    ExtraCodecs.VECTOR3F.fieldOf("sunColor").forGetter { info -> info.sunColor },
                    ExtraCodecs.VECTOR3F.fieldOf("moonColor").forGetter { info -> info.moonColor }
                ).apply(it, ::Info)
            }
        }
    }

    override fun onResourceManagerReload(manager: ResourceManager) {
        val loaded = mutableMapOf<Identifier, Info>()

        for ((file, resource) in lister.listMatchingResources(manager)) {
            try {
                val json = resource.openAsReader().use { JsonParser.parseReader(it) }
                loaded[lister.fileToId(file)] = Info.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(::IllegalStateException)
            } catch (e: Exception) {
                LOGGER.error("(Vibrancy) Skipping sky light {} from {}", file, resource.sourcePackId(), e)
            }
        }

        registry = loaded
    }
}
