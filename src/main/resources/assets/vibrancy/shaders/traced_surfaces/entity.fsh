#version 460
#extension GL_EXT_ray_query : require
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require

// The light that gets to the middle of an entity from one of six sides
#include <vibrancy:traced_terrain.glsl>
#include <vibrancy:traced_surfaces.glsl>
#include <vibrancy:traced_pages.glsl>
#include <vibrancy:traced_gather.glsl>

layout(location = 0) flat in int v_Job;

layout(location = 0) out vec4 fragColor;

void main() {
    Job job = Jobs(u_Work.xy).at[v_Job];
    SurfaceFrame frame = surfaceFrame(job);
    // the middle isn't at a whole block, the rest is in 1/1024 along each axis
    vec3 origin = vec3(job.cell) + vec3(job.index & 1023, job.index >> 10 & 1023, job.index >> 20 & 1023) / 1024.0;
    int part = int(gl_FragCoord.x) % ENTITY_SIDE_WIDTH;
    fragColor = gatherFrom(origin, frame, vec2(0.0), part, ENTITY_SIDE_WIDTH, job.rays) * job.weight;
}
