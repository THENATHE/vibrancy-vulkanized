#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:block_light.glsl>

layout(location = 0) out vec3 v_Position;
layout(location = 1) out vec3 v_ViewPosition;
layout(location = 2) out vec2 v_TexCoord;
layout(location = 3) out vec4 v_Color;
layout(location = 4) out float v_Fade;

#ifdef TERRAIN
#include <vibrancy:terrain_vertex.glsl>
#include <vibrancy:section_fade.glsl>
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

    // added up in the same order as Sodium does, so that depth matches
    vec3 position = (_vert_position + (u_Origin.xyz + sectionOffset())) - u_CameraOffset;

    v_Position = _vert_position + sectionOffset() - u_LightPosition.xyz;
    v_TexCoord = (_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord;
    v_Color = _vert_color;
    v_Fade = sectionFade(u_Surface.x, u_Surface.y);
#else
    vec3 position = Position;

    v_Position = Position - u_LightPosition.xyz;
    v_TexCoord = UV0;
    v_Fade = 1.0;
#ifdef HAS_COLOR
    v_Color = Color;
#else
    v_Color = vec4(1.0);
#endif
#endif

    v_ViewPosition = position;
    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);
}
