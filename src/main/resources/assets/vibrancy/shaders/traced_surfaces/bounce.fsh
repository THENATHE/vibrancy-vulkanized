#version 460
#extension GL_EXT_ray_query : require
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require

// All light that a surface sends out: its own, what it sends back of lamps and the sun, and of what other surfaces send it
#include <vibrancy:traced_terrain.glsl>
#include <vibrancy:traced_surfaces.glsl>
#include <vibrancy:traced_pages.glsl>
#include <vibrancy:traced_gather.glsl>

uniform sampler2D u_DirectTex;
uniform sampler2D u_AlbedoTex;

layout(location = 0) flat in int v_Job;

layout(location = 0) out vec4 fragColor;

void main() {
    Job job = Jobs(u_Work.xy).at[v_Job];

    if (job.rays == 0) {
        fragColor = vec4(0.0);
        return;
    }

    SurfaceFrame frame = surfaceFrame(job);
    vec4 gathered = vec4(0.0);

    for (int i = 0; i < PAGE_SIZE * PAGE_SIZE; i++) {
        vec2 place = vec2(i % PAGE_SIZE, i / PAGE_SIZE) / float(PAGE_SIZE - 1);
        gathered += gatherAt(frame, place, 0, 1, BOUNCE_RAYS);
    }

    vec3 light = gathered.rgb / max(gathered.a, 1.0);
    vec4 direct = texelFetch(u_DirectTex, singleTexel(job.page), 0);
    fragColor = vec4(direct.rgb + light * texelFetch(u_AlbedoTex, singleTexel(job.page), 0).rgb, 1.0);
}
