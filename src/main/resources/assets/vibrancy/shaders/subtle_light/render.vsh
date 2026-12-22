#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:terrain_vertex.glsl>
#include <vibrancy:section_fade.glsl>

layout(push_constant) uniform SubtleLight {
    vec4 u_Origin; // region origin relative to the camera's block, w: brightness
    vec4 u_Tile; // first texel of the section's tile in the light atlas, age and id of the region
};

layout(location = 0) out vec3 v_Position;
layout(location = 1) out vec3 v_ViewPosition;
layout(location = 2) out vec2 v_TexCoord;
layout(location = 3) out vec4 v_Color;
layout(location = 4) out float v_Fade;

void main() {
    _vert_init();

    vec3 position = (_vert_position + (u_Origin.xyz + sectionOffset())) - u_CameraOffset;

    v_Position = _vert_position;
    v_ViewPosition = position;
    v_TexCoord = (_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord;
    v_Color = _vert_color;
    v_Fade = sectionFade(u_Tile.z, u_Tile.w);
    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);
}
