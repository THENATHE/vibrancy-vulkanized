#version 330
#extension GL_ARB_separate_shader_objects : require

#include <vibrancy:water_mask.glsl>

layout(location = 0) in vec2 v_TexCoord;
layout(location = 1) in vec4 v_Color;

uniform sampler2D u_BlockTex;

layout(location = 0) out vec4 fragColor;

void main() {
    if (texture(u_BlockTex, v_TexCoord).a * v_Color.a < 0.01 || isInWaterMask()) {
        discard;
    }

    fragColor = vec4(0.0);
}
