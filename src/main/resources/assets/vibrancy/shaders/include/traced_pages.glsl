// What SurfaceTracer draws: pages that belong to surfaces, or a single texel for each if SINGLE_TEXEL is defined

struct Job {
    ivec3 cell; // relative to the origin of the structure
    uint place; // side, depth in 1/255 and round, a byte each
    int page;
    int index; // of the surface in its section
    uvec2 surfaces;
    uint lamps; // the first one, and their number in the lowest byte
    float weight;
    int rays; // 0 to empty the page
    int unused;
};

struct Lamp {
    vec3 position;
    float radius;
    vec3 color;
    float unused;
};

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer Jobs { Job at[]; };
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer Lamps { Lamp at[]; };

layout(push_constant) uniform TracedPages {
    uvec4 u_Scene; // xy: structure, zw: sections. To filter, xy: table of the lit sections
    uvec4 u_Work; // xy: jobs, zw: lamps
#ifdef FILTER
    vec4 u_TableOrigin; // where the origin of the structure is in that table, in blocks
#else
    vec4 u_SunDirection;
#endif
    vec4 u_SunColor; // w: brightness of things that glow
};

ivec2 singleTexel(int page) {
    return ivec2(page % SINGLE_WIDTH, page / SINGLE_WIDTH);
}

ivec2 pageOrigin(int page) {
    return ivec2(page % PAGES_PER_ROW, page / PAGES_PER_ROW) * PAGE_SIZE;
}

// Where on its surface a job is, with x and y from 0 to 1 along the two axes that follow the one it faces
struct SurfaceFrame {
    vec3 corner;
    vec3 normal;
    vec3 u;
    vec3 v;
};

SurfaceFrame surfaceFrame(Job job) {
    int direction = int(job.place & 0xFFu) % 6;
    int axis = direction >= 4 ? 0 : direction < 2 ? 1 : 2;
    bool isPositive = (direction & 1) != 0;
    float depth = float(job.place >> 8 & 0xFFu) / 255.0;

    SurfaceFrame frame = SurfaceFrame(vec3(job.cell), vec3(0.0), vec3(0.0), vec3(0.0));
    frame.corner[axis] += isPositive ? 1.0 - depth : depth;
    frame.normal[axis] = isPositive ? 1.0 : -1.0;
    frame.u[(axis + 1) % 3] = 1.0;
    frame.v[(axis + 2) % 3] = 1.0;
    return frame;
}
