#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>

layout(push_constant) uniform SurfaceDepth {
    vec4 u_Origin; // region origin relative to the camera's block
};

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;

#ifdef TERRAIN
#include <vibrancy:terrain_vertex.glsl>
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

    vec3 position = (_vert_position + (u_Origin.xyz + sectionOffset())) - u_CameraOffset;
    v_TexCoord = (_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord;
    v_Color = _vert_color;
#else
    vec3 position = Position;
    v_TexCoord = UV0;
#ifdef HAS_COLOR
    v_Color = Color;
#else
    v_Color = vec4(1.0);
#endif
#endif

    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);
}
