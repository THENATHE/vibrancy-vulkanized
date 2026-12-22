// Bounced light from rays, for Sodium's terrain fragment shader. TracedSurfaces keeps it, SurfaceTracer fills it.
#include <vibrancy:traced_surfaces.glsl>

layout(location = 8) flat in int v_TracedSection; // its place in the table

uniform sampler2D u_TracedLight;

// same as in SurfaceTracer
const int TRACED_PAGE_SIZE = 5;
// what AmbientSolver.MAX_BOUNCE is, which the volume is a part of
const float TRACED_SCALE = 1.0 / 0.3;
// blocks from the camera where the light of the volume takes over, lower than wide like TracedSurfaces' range
const float TRACED_FADE_START = 48.0;
const float TRACED_FADE_LENGTH = 16.0;

// position is relative to the section. Returns the light of the surface there, and how much of it to use instead of the
// volume's in w. That is none of it for plants and other shapes without straight sides.
vec4 tracedLight(vec3 position, vec3 normal, vec3 away) {
    vec3 facing = abs(normal);
    int axis = facing.x > 0.999 ? 0 : facing.y > 0.999 ? 1 : facing.z > 0.999 ? 2 : -1;
    float fade = clamp((TRACED_FADE_START + TRACED_FADE_LENGTH - max(max(away.x, away.z), away.y * 2.0)) / TRACED_FADE_LENGTH, 0.0, 1.0);

    if (axis < 0 || fade <= 0.0) {
        return vec4(0.0);
    }

    LitSection section = LitSections(u_AmbientTraced.xy).at[v_TracedSection];

    if (section.surfaces == uvec2(0u)) {
        return vec4(0.0);
    }

    bool isPositive = normal[axis] > 0.0;
    vec3 behind = position;
    behind[axis] -= isPositive ? 0.01 : -0.01;
    ivec3 cell = clamp(ivec3(floor(behind)), 0, 15);
    vec3 inBlock = clamp(position - vec3(cell), 0.0, 1.0);
    float depth = isPositive ? 1.0 - inBlock[axis] : inBlock[axis];
    bool isOutside = depth < OUTSIDE_DEPTH;

    Surfaces surfaces = Surfaces(section.surfaces);
    int found = findSurface(surfaces.cells[cellIndex(cell)], sideOf(axis, isPositive) + (isOutside ? 0 : INSIDE));

    if (found < 0) {
        return vec4(0.0);
    }

    SurfaceRecord surface = surfaces.at[found];

    // a block can have several inside, only the largest is known
    if (surface.page < 0 || (!isOutside && abs(surfaceDepth(surface) - depth) > 0.01)) {
        return vec4(0.0);
    }

    ivec2 size = textureSize(u_TracedLight, 0);
    int pagesPerRow = size.x / TRACED_PAGE_SIZE;
    vec2 page = vec2(surface.page % pagesPerRow, surface.page / pagesPerRow) * float(TRACED_PAGE_SIZE);
    vec2 place = vec2(inBlock[(axis + 1) % 3], inBlock[(axis + 2) % 3]);
    vec4 light = textureLod(u_TracedLight, (page + 0.5 + place * float(TRACED_PAGE_SIZE - 1)) / vec2(size), 0.0);

    return light.a > 0.02 ? vec4(light.rgb / light.a * TRACED_SCALE, section.strength * fade) : vec4(0.0);
}
