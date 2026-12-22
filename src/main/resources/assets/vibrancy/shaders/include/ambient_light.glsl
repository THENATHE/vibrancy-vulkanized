// Added to Sodium's terrain fragment shader, see AmbientTerrain. Takes over the game's light from the vertex shader.
#ifndef OIT_ALPHA_ONLY
#include <vibrancy:ambient_volume.glsl>
#include <vibrancy:pixel_alignment.glsl>

layout(location = 4) in vec3 v_AmbientPosition;
layout(location = 5) in vec3 v_AmbientView;
#ifdef SMOOTH_LIGHT
layout(location = 6) in vec2 v_AmbientCoord;
#else
layout(location = 6) in vec3 v_AmbientLight;
#endif
layout(location = 7) flat in vec3 v_AmbientTile;

#ifdef SMOOTH_LIGHT
uniform sampler2D u_LightTex;
uniform sampler2D u_AmbientLevels;
#endif
#ifdef BOUNCED_LIGHT
uniform sampler2D u_AmbientBounce;
#endif
#ifdef TRACED_LIGHT
#include <vibrancy:traced_light.glsl>
#endif

vec4 sampleAmbientLayer(sampler2D volume, vec2 texel, float layer) {
    vec2 origin = v_AmbientTile.xy + vec2(mod(layer, AMBIENT_LAYERS_PER_ROW), floor(layer / AMBIENT_LAYERS_PER_ROW)) * AMBIENT_GRID;
    return textureLod(volume, (origin + texel) / vec2(textureSize(volume, 0)), 0.0);
}

// Blocks without a value are black with an alpha of 0, dividing by it leaves them out of the filter
vec4 sampleAmbient(sampler2D volume, vec3 position) {
    vec3 texel = clamp(position + AMBIENT_MARGIN, 0.5, AMBIENT_GRID - 0.5);
    float layer = texel.z - 0.5;
    float base = floor(layer);
    vec4 value = mix(
        sampleAmbientLayer(volume, texel.xy, base),
        sampleAmbientLayer(volume, texel.xy, min(base + 1.0, AMBIENT_GRID - 1.0)),
        layer - base
    );
    return value.a > 0.02 ? vec4(value.rgb / value.a, 1.0) : vec4(0.0);
}

#ifdef SMOOTH_LIGHT
// The game's light with a round falloff that is steep near lamps, and brighter on surfaces that face them. Both keep the
// average brightness of a lit place where it was.
vec3 smoothLight(vec3 position, vec3 normal, float strength) {
    vec2 coord = v_AmbientCoord;
    vec4 levels = sampleAmbient(u_AmbientLevels, position);
    strength *= levels.a;

    // only blocks that glow themselves are at full strength
    float blockStrength = coord.x > 247.0 / 256.0 ? 0.0 : strength;
    coord = mix(coord, levels.xy * (240.0 / 256.0) + 8.0 / 256.0, vec2(blockStrength, strength));

    vec3 light = textureLod(u_LightTex, coord, 0.0).rgb;

    if (blockStrength > 0.0) {
        vec3 withoutLamps = textureLod(u_LightTex, vec2(8.0 / 256.0, coord.y), 0.0).rgb;
        vec4 ahead = sampleAmbient(u_AmbientLevels, position + normal * 0.9);
        float towardsLight = ahead.a > 0.0 ? clamp((ahead.x - levels.x) * 14.0, -1.0, 1.0) : 0.0;
        // same as in AmbientSampler
        float gain = (0.6 + 1.6 * levels.x * levels.x * levels.x) * (1.0 + 0.4 * towardsLight);
        light = withoutLamps + (light - withoutLamps) * mix(1.0, gain, blockStrength);
    }

    return light;
}
#endif

vec3 ambientLight() {
    // half a block in front of the surface is the middle of the block its light comes from
    vec3 normal = faceNormal(dFdx(v_AmbientView), dFdy(v_AmbientView), v_AmbientView);
    vec3 position = v_AmbientPosition + normal * 0.5;
    vec3 away = abs(v_AmbientView);
    // the volume is lower than it is wide
    float reach = max(max(away.x, away.z), away.y * 1.4);
    float strength = v_AmbientTile.z;

#ifdef SMOOTH_LIGHT
    vec3 light = smoothLight(position, normal, strength * clamp((u_AmbientRange.x - reach) * u_AmbientRange.z, 0.0, 1.0));
#else
    vec3 light = v_AmbientLight;
#endif

#ifdef BOUNCED_LIGHT
    float bounceStrength = strength * clamp((u_AmbientRange.y - reach) * u_AmbientRange.z, 0.0, 1.0);

#ifdef TRACED_LIGHT
    vec4 traced = tracedLight(v_AmbientPosition, normal, away);
    // the volume's part is less where the section isn't known to it yet
    bounceStrength = mix(bounceStrength, 1.0, traced.a);
#endif

    if (bounceStrength > 0.0) {
        // fills in what is dark, and leaves what is already bright. The same for all channels, or warm light would turn green
        float darkness = max(1.0 - max(light.r, max(light.g, light.b)), 0.0);
        vec3 bounced = sampleAmbient(u_AmbientBounce, position).rgb;
#ifdef TRACED_LIGHT
        bounced = mix(bounced, traced.rgb, traced.a);
#endif
        light += bounced * (bounceStrength * u_AmbientOrigin.w * darkness);
    }
#endif

    return light;
}
#endif
