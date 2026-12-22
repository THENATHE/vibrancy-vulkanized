#version 330
#extension GL_ARB_separate_shader_objects : require

#include <vibrancy:shadow_map.glsl>
#include <sodium:chunk_material.glsl>

layout(push_constant) uniform SkyShadowMap {
    mat4 u_SkyMat;
    vec4 u_Origin; // terrain: region origin relative to the point the map is centred on, w: alpha below which entities are left out
};

uniform sampler2D u_BlockTex;

layout(location = 0) flat out float v_AlphaCutoff;
layout(location = 1) out vec2 v_TexCoord;
layout(location = 2) out vec4 v_Color;

#ifdef TERRAIN
#include <vibrancy:terrain_vertex.glsl>

const float SUB_TEXEL_PRECISION = 256.0;
#else
layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
#ifdef HAS_COLOR
layout(location = 2) in vec4 Color;
#endif
#endif

void main() {
#ifdef TERRAIN
    _vert_init();

    vec3 position = _vert_position + sectionOffset() + u_Origin.xyz;
    // same inset as Sodium's u_TexCoordShrink, whose buffer is not filled yet when the maps are drawn
    vec2 inset = 1.0 / 32768.0 - 1.0 / (vec2(textureSize(u_BlockTex, 0)) * SUB_TEXEL_PRECISION);

    v_AlphaCutoff = _material_alpha_cutoff(_material_params);
    v_TexCoord = _vert_tex_diffuse_coord_bias * inset + _vert_tex_diffuse_coord;
    v_Color = _vert_color;
#else
    vec3 position = Position;

    v_AlphaCutoff = u_Origin.w;
    v_TexCoord = UV0;
#ifdef HAS_COLOR
    v_Color = Color;
#else
    v_Color = vec4(1.0);
#endif
#endif

    vec3 mapped = skyLightFisheye((u_SkyMat * vec4(position, 1.0)).xyz);
    gl_Position = vec4(mapped.xy, reversedDepthToClip(0.5 - mapped.z * 0.5, 1.0), 1.0);
}
