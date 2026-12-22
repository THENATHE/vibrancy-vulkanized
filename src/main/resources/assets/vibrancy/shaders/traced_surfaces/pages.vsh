#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require

#include <vibrancy:traced_pages.glsl>

layout(location = 0) flat out int v_Job;

const vec2 CORNERS[6] = vec2[](vec2(0.0), vec2(1.0, 0.0), vec2(1.0), vec2(0.0), vec2(1.0), vec2(0.0, 1.0));

void main() {
    v_Job = gl_VertexIndex / 6;
    int page = Jobs(u_Work.xy).at[v_Job].page;

#if defined(ENTITY_WIDTH)
    vec2 texel = vec2(page % ENTITY_WIDTH, page / ENTITY_WIDTH) + CORNERS[gl_VertexIndex % 6] * vec2(ENTITY_SIDE_WIDTH, 1.0);
#elif defined(SINGLE_TEXEL)
    vec2 texel = vec2(singleTexel(page)) + CORNERS[gl_VertexIndex % 6];
#else
    vec2 texel = vec2(pageOrigin(page)) + CORNERS[gl_VertexIndex % 6] * float(PAGE_SIZE);
#endif

    gl_Position = vec4(texel / vec2(TARGET_WIDTH, TARGET_HEIGHT) * 2.0 - 1.0, 0.0, 1.0);
}
