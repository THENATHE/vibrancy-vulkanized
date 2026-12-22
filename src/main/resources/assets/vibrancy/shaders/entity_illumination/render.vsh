#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in ivec2 UV2;
#ifdef HAS_COLOR
layout(location = 3) in vec4 Color;
#endif

layout(location = 0) out vec3 v_ViewPosition;
layout(location = 1) out vec2 v_TexCoord;
layout(location = 2) out vec4 v_Color;
layout(location = 3) out vec2 v_LightCoord;

void main() {
    v_ViewPosition = Position;
    v_TexCoord = UV0;
#ifdef HAS_COLOR
    v_Color = Color;
#else
    v_Color = vec4(1.0);
#endif
    v_LightCoord = clamp(vec2(UV2) / 256.0 + 0.5 / 16.0, 0.5 / 16.0, 15.5 / 16.0);
    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(Position, 1.0);
}
