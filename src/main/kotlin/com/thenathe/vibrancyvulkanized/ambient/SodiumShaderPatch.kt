package com.thenathe.vibrancyvulkanized.ambient

/** Adds the lines that read [AmbientLight] to Sodium's terrain shaders. Returns null if their place can't be found. */
object SodiumShaderPatch {
    fun vertex(source: String): String? = source
        .insertAfter("#include <sodium:chunk_vertex.glsl>", "\n#include <vibrancy:ambient_vertex.glsl>")
        ?.replaceOnce("texture(u_LightTex, _vert_tex_light_coord)", "takeLight(texture(u_LightTex, _vert_tex_light_coord))")
        ?.replaceOnce("gl_Position =", "passAmbientLight(position, u_RegionOffset);\n    gl_Position =")

    fun fragment(source: String): String? = source
        .insertAfter("#include <sodium:chunk_material.glsl>", "\n#include <vibrancy:ambient_light.glsl>")
        ?.replaceOnce("color *= v_Color;", "color *= v_Color;\n#ifndef OIT_ALPHA_ONLY\n    color.rgb *= ambientLight();\n#endif\n")

    /** Lets a shader read memory by its address. Extensions have to come right after the first line. */
    fun withAddresses(source: String): String = source.replaceFirst(
        "\n",
        "\n#extension GL_EXT_buffer_reference : require\n#extension GL_EXT_buffer_reference_uvec2 : require\n"
    )

    private fun String.insertAfter(anchor: String, text: String) = replaceOnce(anchor, anchor + text)

    private fun String.replaceOnce(old: String, new: String): String? =
        if (indexOf(old) >= 0 && indexOf(old) == lastIndexOf(old)) replace(old, new) else null
}
