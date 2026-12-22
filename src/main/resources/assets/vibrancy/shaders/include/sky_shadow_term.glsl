// The sky light counterpart of shadow_term.glsl:
// vec3 skyLightShadow(vec3 shadowPosition, int flags)
#ifdef SHADOW_MAPS
#include <vibrancy:shadow_map.glsl>

uniform sampler2D u_ShadowTex;
uniform sampler2D u_DynamicShadowTex;
uniform sampler2D u_DynamicTintTex;
uniform sampler2D u_DynamicTintDepthTex;
uniform sampler2D u_TranslucentColorTex;
uniform sampler2D u_TranslucentDepthTex;

const int FLAG_DYNAMIC = 1;
const int FLAG_TRANSLUCENT = 2;
const int FLAG_DYNAMIC_TINT = 4;
// Keeps surfaces from shadowing themselves. Depth goes through the fisheye as well, so this is a thirtieth of a block next to
// the camera and grows with distance like the map's pixels do, to about 0.7 blocks at 64 blocks.
const float SKY_SHADOW_OFFSET = 1e-3;

vec4 sampleSkyMap(sampler2D map, vec2 coords) {
    ivec2 size = textureSize(map, 0);
    return fetchLinear(map, coords * vec2(size), ivec2(0), size - 1);
}

vec3 skyLightShadow(vec3 shadowPosition, int flags) {
    // reversed depth, larger is closer to the light
    float self = 1.0 - shadowPosition.z + SKY_SHADOW_OFFSET;

    if (sampleSkyMap(u_ShadowTex, shadowPosition.xy).r > self) {
        return vec3(0.0);
    }

    if ((flags & FLAG_DYNAMIC) != 0 && sampleSkyMap(u_DynamicShadowTex, shadowPosition.xy).r > self) {
        return vec3(0.0);
    }

    vec3 light = vec3(1.0);

    if ((flags & FLAG_TRANSLUCENT) != 0 && sampleSkyMap(u_TranslucentDepthTex, shadowPosition.xy).r > self) {
        vec4 tint = sampleSkyMap(u_TranslucentColorTex, shadowPosition.xy);
        light = mix(tint.rgb, vec3(1.0), tint.a);
    }

    if ((flags & FLAG_DYNAMIC_TINT) != 0 && sampleSkyMap(u_DynamicTintDepthTex, shadowPosition.xy).r > self) {
        vec4 tint = sampleSkyMap(u_DynamicTintTex, shadowPosition.xy);
        light *= mix(tint.rgb, vec3(1.0), tint.a);
    }

    return light;
}
#endif
