#include <sodium:chunk_vertex.glsl>

// Where the vertex's section starts within its region, by Sodium's LocalSectionIndex
vec3 sectionOffset() {
    return vec3((_draw_id >> 5u) & 7u, _draw_id & 3u, (_draw_id >> 2u) & 7u) * 16.0;
}
