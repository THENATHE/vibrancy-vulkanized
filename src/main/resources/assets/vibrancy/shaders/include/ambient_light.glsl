// Added to Sodium's terrain fragment shader, see AmbientTerrain. Takes over the game's light from the vertex shader.
#ifndef OIT_ALPHA_ONLY
#include <vibrancy:ambient_volume.glsl>
#include <vibrancy:pixel_alignment.glsl>

layout(location = 4) in vec3 v_AmbientPosition;
layout(location = 5) in vec3 v_AmbientView;
layout(location = 6) in vec2 v_AmbientCoord;
layout(location = 7) flat in vec3 v_AmbientTile;

uniform sampler2D u_LightTex;

#ifdef SMOOTH_LIGHT
uniform sampler2D u_AmbientLevels;
#endif
#ifdef BOUNCED_LIGHT
uniform sampler2D u_AmbientBounce;
#endif

vec4 sampleAmbientLayer(sampler2D volume, vec2 texel, float layer) {
    vec2 origin = v_AmbientTile.xy + vec2(mod(layer, AMBIENT_LAYERS_PER_ROW), floor(layer / AMBIENT_LAYERS_PER_ROW)) * AMBIENT_GRID;
    return textureLod(volume, (origin + texel) / vec2(textureSize(volume, 0)), 0.0);
}

// Blocks without a value are black with an alpha of 0, dividing by it leaves them out of the filter
vec4 sampleAmbient(sampler2D volume, vec3 position) {
    vec3 texel = clamp(position + 1.0, 0.5, AMBIENT_GRID - 0.5);
    float layer = texel.z - 0.5;
    float base = floor(layer);
    vec4 value = mix(
        sampleAmbientLayer(volume, texel.xy, base),
        sampleAmbientLayer(volume, texel.xy, min(base + 1.0, AMBIENT_GRID - 1.0)),
        layer - base
    );
    return value.a > 0.02 ? vec4(value.rgb / value.a, 1.0) : vec4(0.0);
}

vec3 ambientLight() {
    vec2 coord = v_AmbientCoord;

    // half a block in front of the surface is the middle of the block its light comes from
    vec3 normal = faceNormal(dFdx(v_AmbientView), dFdy(v_AmbientView), v_AmbientView);
    vec3 position = v_AmbientPosition + normal * 0.5;
    vec3 away = abs(v_AmbientView);
    // the volume is lower than it is wide
    float reach = max(max(away.x, away.z), away.y * 1.4);
    float strength = v_AmbientTile.z;

#ifdef SMOOTH_LIGHT
    float levelStrength = strength * clamp((u_AmbientRange.x - reach) * u_AmbientRange.z, 0.0, 1.0);

    if (levelStrength > 0.0) {
        vec4 levels = sampleAmbient(u_AmbientLevels, position);
        vec2 smoothed = levels.xy * (240.0 / 256.0) + 8.0 / 256.0;
        // only blocks that glow themselves are at full strength
        coord.x = mix(coord.x, smoothed.x, coord.x > 247.0 / 256.0 ? 0.0 : levelStrength * levels.a);
        coord.y = mix(coord.y, smoothed.y, levelStrength * levels.a);
    }
#endif

    vec3 light = textureLod(u_LightTex, coord, 0.0).rgb;

#ifdef BOUNCED_LIGHT
    float bounceStrength = strength * clamp((u_AmbientRange.y - reach) * u_AmbientRange.z, 0.0, 1.0) * u_AmbientOrigin.w;

    if (bounceStrength > 0.0) {
        // fills in what is dark, and leaves what is already bright
        light += sampleAmbient(u_AmbientBounce, position).rgb * bounceStrength * (1.0 - light);
    }
#endif

    return light;
}
#endif
