#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:light_fog.glsl>
#include <vibrancy:water_mask.glsl>

layout(push_constant) uniform SubtleLight {
    vec4 u_Origin;
    vec4 u_Tile;
};

layout(location = 0) in vec3 v_Position;
layout(location = 1) in vec3 v_ViewPosition;
layout(location = 2) in vec2 v_TexCoord;
layout(location = 3) in vec4 v_Color;
layout(location = 4) in float v_Fade;

uniform sampler2D u_BlockTex;
uniform sampler2D u_LightTex;

layout(location = 0) out vec4 fragColor;

// A section is a 18x18x18 grid (one block of padding), its layers laid out six to a row
const float GRID_SIZE = 18.0;
const float LAYERS_PER_ROW = 6.0;

vec3 sampleLayer(vec2 texel, float layer) {
    vec2 origin = u_Tile.xy + vec2(mod(layer, LAYERS_PER_ROW), floor(layer / LAYERS_PER_ROW)) * GRID_SIZE;
    return textureLod(u_LightTex, (origin + texel) / vec2(textureSize(u_LightTex, 0)), 0.0).rgb;
}

vec3 sampleLight(vec3 position) {
    // staying half a texel inside keeps the filter off neighbouring layers
    vec3 texel = clamp(position + 1.0, 0.5, GRID_SIZE - 0.5);
    float layer = texel.z - 0.5;
    float base = floor(layer);

    return mix(sampleLayer(texel.xy, base), sampleLayer(texel.xy, min(base + 1.0, GRID_SIZE - 1.0)), layer - base);
}

void main() {
    vec4 color = texture(u_BlockTex, v_TexCoord) * v_Color;

    if (isInWaterMask()) {
        discard;
    }

    vec3 light = sampleLight(v_Position) * 4.0 /* TODO */ * u_Origin.w;
    fragColor = vec4(color.rgb * light * color.a * lightFogFade(v_ViewPosition) * v_Fade, 0.0);
}
