// Added to Sodium's terrain vertex shader, see AmbientTerrain
#include <vibrancy:ambient_volume.glsl>

layout(location = 4) out vec3 v_AmbientPosition; // relative to the section
layout(location = 5) out vec3 v_AmbientView; // relative to the camera
layout(location = 6) out vec2 v_AmbientCoord; // the game's own light
layout(location = 7) flat out vec3 v_AmbientTile; // first texel of the section's tile, z: strength

uniform sampler2D u_AmbientTable;

void passAmbientLight(vec3 viewPosition, vec3 regionOffset) {
    // of the section, relative to the camera's block like Sodium's region offset
    vec3 origin = regionOffset + vec3((_draw_id >> 5u) & 7u, _draw_id & 3u, (_draw_id >> 2u) & 7u) * 16.0;
    ivec3 section = ivec3(mod(floor((origin + u_AmbientOrigin.xyz) / 16.0 + 0.5), AMBIENT_TABLE));
    vec3 entry = texelFetch(u_AmbientTable, ivec2(section.x, section.y * int(AMBIENT_TABLE.z) + section.z), 0).xyz;

    v_AmbientPosition = _vert_position;
    v_AmbientView = viewPosition;
    v_AmbientCoord = _vert_tex_light_coord;
    v_AmbientTile = vec3(floor(entry.xy * 255.0 + 0.5) * AMBIENT_TILE, entry.z);
}
