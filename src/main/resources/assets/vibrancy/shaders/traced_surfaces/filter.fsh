#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require

// Evens out what is left of the pattern of rays, along the flat surface that a page is a part of. This is what is drawn.
#include <vibrancy:traced_surfaces.glsl>
#include <vibrancy:traced_pages.glsl>

uniform sampler2D u_GatheredTex;

layout(location = 0) flat in int v_Job;

layout(location = 0) out vec4 fragColor;

const int REACH = 3;
const float SPREAD = 2.0;
// how different the light can be, as a part of itself, for it not to be an edge that has to stay
const float TOLERANCE = 0.7;

// The page next to that of the job, or -1. Has to be on the same plane.
int neighborPage(Job job, ivec3 step) {
    ivec3 cell = job.cell + ivec3(u_TableOrigin.xyz) + step;
    ivec3 section = (cell >> 4) % LIT_SECTIONS;
    uvec2 address = LitSections(u_Scene.xy).at[(section.y * LIT_SECTIONS.z + section.z) * LIT_SECTIONS.x + section.x].surfaces;

    if (address == uvec2(0u)) {
        return -1;
    }

    Surfaces surfaces = Surfaces(address);
    int found = findSurface(surfaces.cells[cellIndex(cell & 15)], int(job.place & 0xFFu));

    if (found < 0 || (surfaces.at[found].tintAndDepth >> 24) != (job.place >> 8 & 0xFFu)) {
        return -1;
    }

    return surfaces.at[found].page;
}

float brightness(vec3 light) {
    return dot(light, vec3(0.3, 0.59, 0.11));
}

void main() {
    Job job = Jobs(u_Work.xy).at[v_Job];

    if (job.rays == 0) {
        fragColor = vec4(0.0);
        return;
    }

    ivec2 texel = ivec2(gl_FragCoord.xy) - pageOrigin(job.page);
    SurfaceFrame frame = surfaceFrame(job);
    ivec3 u = ivec3(frame.u);
    ivec3 v = ivec3(frame.v);
    // of the 3 x 3 blocks around the texel
    int pages[9];

    for (int i = 0; i < 9; i++) {
        ivec2 step = ivec2(i % 3, i / 3) - 1;
        // only those that the kernel gets to
        bool isInReach = all(greaterThan(texel + REACH, step * (PAGE_SIZE - 1))) && all(lessThan(texel - REACH, (step + 1) * (PAGE_SIZE - 1)));
        pages[i] = i == 4 ? job.page : isInReach ? neighborPage(job, u * step.x + v * step.y) : -1;
    }

    // light doesn't get around the corner of two walls
    for (int i = 0; i < 9; i += 2) {
        if (i != 4 && pages[3 + i % 3] < 0 && pages[i / 3 * 3 + 1] < 0) {
            pages[i] = -1;
        }
    }

    vec4 lights[(2 * REACH + 1) * (2 * REACH + 1)];
    vec4 near = vec4(0.0);

    for (int i = 0; i < lights.length(); i++) {
        ivec2 offset = ivec2(i % (2 * REACH + 1), i / (2 * REACH + 1)) - REACH;
        ivec2 place = texel + offset;
        // the last texel of a page is at the same point as the first of the next
        ivec2 step = ivec2(greaterThan(place, ivec2(PAGE_SIZE - 1))) - ivec2(lessThan(place, ivec2(0)));
        int page = pages[(step.y + 1) * 3 + step.x + 1];
        lights[i] = page < 0 ? vec4(0.0) : texelFetch(u_GatheredTex, pageOrigin(page) + place - step * (PAGE_SIZE - 1), 0);

        // not covered in every round
        if (lights[i].a > 0.0) {
            lights[i] /= lights[i].a;
        }

        if (max(abs(offset.x), abs(offset.y)) <= 1) {
            near += lights[i];
        }
    }

    if (near.a == 0.0) {
        fragColor = vec4(0.0);
        return;
    }

    float expected = brightness(near.rgb / near.a);
    vec4 sum = vec4(0.0);

    for (int i = 0; i < lights.length(); i++) {
        vec2 offset = vec2(i % (2 * REACH + 1), i / (2 * REACH + 1)) - float(REACH);
        float difference = (brightness(lights[i].rgb) - expected) / (expected * TOLERANCE + 1e-4);
        sum += lights[i] * exp(-dot(offset, offset) / (2.0 * SPREAD * SPREAD) - difference * difference);
    }

    fragColor = sum.a > 1e-3 ? vec4(sum.rgb / sum.a, 1.0) * job.weight : vec4(near.rgb / near.a, 1.0) * job.weight;
}
