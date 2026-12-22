#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:pixel_alignment.glsl>
#include <vibrancy:light_fog.glsl>
#include <vibrancy:water_mask.glsl>

layout(push_constant) uniform SubtleLight {
    vec4 u_Origin;
    vec4 u_Tile;
    vec4 u_Flicker;
};

layout(location = 0) in vec3 v_Position;
layout(location = 1) in vec3 v_ViewPosition;
layout(location = 2) in vec2 v_TexCoord;
layout(location = 3) in vec4 v_Color;
layout(location = 4) in float v_Fade;
layout(location = 5) in float v_Flicker;

uniform sampler2D u_BlockTex;
uniform sampler2D u_LightTex;

layout(location = 0) out vec4 fragColor;

// A section is a 18x18x18 grid (one block of padding), its layers laid out six to a row
const float GRID_SIZE = 18.0;
const float LAYERS_PER_ROW = 6.0;

const float BRIGHTNESS = 2.0;

vec4 sampleLayer(vec2 texel, float layer) {
    vec2 origin = u_Tile.xy + vec2(mod(layer, LAYERS_PER_ROW), floor(layer / LAYERS_PER_ROW)) * GRID_SIZE;
    return textureLod(u_LightTex, (origin + texel) / vec2(textureSize(u_LightTex, 0)), 0.0);
}

// Colour, and how much it flickers
vec4 sampleLight(vec3 position) {
    // staying half a texel inside keeps the filter off neighbouring layers
    vec3 texel = clamp(position + 1.0, 0.5, GRID_SIZE - 0.5);
    float layer = texel.z - 0.5;
    float base = floor(layer);

    return mix(sampleLayer(texel.xy, base), sampleLayer(texel.xy, min(base + 1.0, GRID_SIZE - 1.0)), layer - base);
}

void main() {
    // derivatives are undefined after a discard
    vec4 color = texture(u_BlockTex, v_TexCoord) * v_Color;
    vec3 normal = faceNormal(dFdx(v_ViewPosition), dFdy(v_ViewPosition), v_ViewPosition);

    if (isInWaterMask()) {
        discard;
    }

    // Half a block in front of the surface, which is where its light comes from. Any closer and faces of solid blocks would
    // be lit from inside of them, also when the light is on the other side.
    vec4 light = sampleLight(v_Position + normal * 0.5);
    light.rgb *= BRIGHTNESS * u_Origin.w * (1.0 + light.a * v_Flicker);
    fragColor = vec4(color.rgb * light.rgb * color.a * lightFogFade(v_ViewPosition) * v_Fade, 0.0);
}
