#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) flat in float v_AlphaCutoff;
layout(location = 1) in vec2 v_TexCoord;
layout(location = 2) in vec4 v_Color;

uniform sampler2D u_BlockTex;

#ifdef WRITE_COLOR
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    vec4 color = texture(u_BlockTex, v_TexCoord) * v_Color;

    if (color.a < v_AlphaCutoff) {
        discard;
    }

#ifdef WRITE_COLOR
#ifdef TERRAIN
    fragColor = color;
#else
    // textures of the transmission atlas have the light that gets through as it is in alpha, those of entities the opposite
    fragColor = vec4(color.rgb, 1.0 - color.a);
#endif
#endif
}
