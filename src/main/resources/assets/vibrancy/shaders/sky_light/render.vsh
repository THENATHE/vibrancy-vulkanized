#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:terrain_vertex.glsl>
#include <vibrancy:shadow_map.glsl>
#include <vibrancy:sky_light.glsl>

layout(location = 0) out vec3 v_ShadowPosition;
layout(location = 1) out vec3 v_ViewPosition;
layout(location = 2) out vec2 v_TexCoord;
layout(location = 3) out vec4 v_Color;
layout(location = 4) out float v_SkyLevel;

void main() {
    _vert_init();

    vec3 blockPosition = _vert_position + (u_Origin.xyz + sectionOffset());
    vec3 position = blockPosition - u_CameraOffset;

    v_ShadowPosition = skyLightFisheye((u_SkyMat * vec4(blockPosition, 1.0)).xyz) * 0.5 + 0.5;
    v_ViewPosition = position;
    v_TexCoord = (_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord;
    v_Color = _vert_color;
    v_SkyLevel = clamp((_vert_tex_light_coord.y * 256.0 - 8.0) / 240.0, 0.0, 1.0);
    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);
}
