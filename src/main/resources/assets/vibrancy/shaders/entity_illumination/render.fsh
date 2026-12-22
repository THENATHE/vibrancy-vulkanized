#version 330
#extension GL_ARB_separate_shader_objects : require

// Bounced light on entities, from the side that each face looks to
#include <sodium:globals.glsl>
#include <vibrancy:pixel_alignment.glsl>
#include <vibrancy:light_fog.glsl>

layout(push_constant) uniform EntityIllumination {
    vec4 u_Illumination; // x: row of the entity in the texture, y: strength
};

layout(location = 0) in vec3 v_ViewPosition;
layout(location = 1) in vec2 v_TexCoord;
layout(location = 2) in vec4 v_Color;
layout(location = 3) in vec2 v_LightCoord;

uniform sampler2D u_BlockTex;
uniform sampler2D u_LightTex;
uniform sampler2D u_EntityLightTex;

// same as ENTITY_SIDE_WIDTH in SurfaceTracer
const int SIDE_WIDTH = 4;

layout(location = 0) out vec4 fragColor;

// in the game's order of sides: down, up, north, south, west, east
vec4 sideLight(int side) {
    ivec2 first = ivec2(side * SIDE_WIDTH, int(u_Illumination.x));
    vec4 light = vec4(0.0);

    for (int part = 0; part < SIDE_WIDTH; part++) {
        light += texelFetch(u_EntityLightTex, first + ivec2(part, 0), 0);
    }

    return light;
}

void main() {
    vec4 color = texture(u_BlockTex, v_TexCoord) * v_Color;
    vec3 normal = faceNormal(dFdx(v_ViewPosition), dFdy(v_ViewPosition), v_ViewPosition);
    vec3 share = normal * normal;
    vec4 light = sideLight(normal.y > 0.0 ? 1 : 0) * share.y + sideLight(normal.z > 0.0 ? 3 : 2) * share.z + sideLight(normal.x > 0.0 ? 5 : 4) * share.x;

    if (light.a < 0.01) {
        fragColor = vec4(0.0);
        return;
    }

    // like on terrain, what is bright already gets less
    vec3 before = texture(u_LightTex, v_LightCoord).rgb;
    float darkness = max(1.0 - max(before.r, max(before.g, before.b)), 0.0);
    fragColor = vec4(color.rgb * light.rgb / light.a * (color.a * darkness * u_Illumination.y * lightFogFade(v_ViewPosition)), 0.0);
}
