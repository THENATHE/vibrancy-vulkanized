// Added to Sodium's terrain vertex shader, see AmbientTerrain
#include <vibrancy:ambient_volume.glsl>

layout(location = 4) out vec3 v_AmbientPosition; // relative to the section
layout(location = 5) out vec3 v_AmbientView; // relative to the camera
#ifdef SMOOTH_LIGHT
layout(location = 6) out vec2 v_AmbientCoord; // the game's own light, looked up per pixel
#else
layout(location = 6) out vec3 v_AmbientLight; // the game's own light, the way the game does it
#endif
layout(location = 7) flat out vec3 v_AmbientTile; // first texel of the section's tile, z: strength
#ifdef TRACED_LIGHT
layout(location = 8) flat out int v_TracedSection; // its place in TracedSurfaces' table
#endif

uniform sampler2D u_AmbientTable;

void passAmbientLight(vec3 viewPosition, vec3 regionOffset) {
    // of the section, relative to the camera's block like Sodium's region offset
    vec3 origin = regionOffset + vec3((_draw_id >> 5u) & 7u, _draw_id & 3u, (_draw_id >> 2u) & 7u) * 16.0;
    ivec3 section = ivec3(mod(floor((origin + u_AmbientOrigin.xyz) / 16.0 + 0.5), AMBIENT_TABLE));
    vec3 entry = texelFetch(u_AmbientTable, ivec2(section.x, section.y * int(AMBIENT_TABLE.z) + section.z), 0).xyz;

    v_AmbientPosition = _vert_position;
    v_AmbientView = viewPosition;
#ifdef SMOOTH_LIGHT
    v_AmbientCoord = _vert_tex_light_coord;
#endif
#ifdef TRACED_LIGHT
    v_TracedSection = (section.y * int(AMBIENT_TABLE.z) + section.z) * int(AMBIENT_TABLE.x) + section.x;
#endif
    v_AmbientTile = vec3(floor(entry.xy * 255.0 + 0.5) * AMBIENT_TILE, entry.z);
}

// Keeps the light that Sodium would multiply its color by for the fragment shader
vec4 takeLight(vec4 light) {
#ifndef SMOOTH_LIGHT
    v_AmbientLight = light.rgb;
#endif
    return vec4(1.0);
}
