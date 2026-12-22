// Sends rays from a surface and brings back the light of the surfaces they end at. Needs traced_terrain.glsl,
// traced_surfaces.glsl and traced_pages.glsl.
uniform sampler2D u_RadianceTex;

const float RAY_LENGTH = 16.0;
// a texel at the very edge would start its rays in the wall next to it
const float EDGE = 1.0 / 32.0;
// Meeting the back of something this close means that the point is covered, by the foot of a wall for example. Such a texel
// stays empty, or the shade in it would leak out from under the wall.
const float COVERED_DISTANCE = 1.5;
const float COVERED_PART = 0.25;

const float GOLDEN_ANGLE = 2.39996323;

// Shifts the directions of the rays, so that points next to each other complete each other and even out in the filter.
// Depends on nothing but the place in the world, so that every time gives the same result.
vec2 raySetShift(ivec3 place) {
    return fract(vec2(dot(vec3(place), vec3(0.8191725, 0.6710436, 0.5497005)), dot(vec3(place), vec3(0.5698403, 0.7548777, 0.6180340))));
}

// The page of the surface at a point where a ray ended, -1 if it has none
int pageAt(vec3 point, vec3 direction, uvec2 address) {
    if (address == uvec2(0u)) {
        return -1;
    }

    Surfaces surfaces = Surfaces(address);
    vec3 toBorder = abs(point - round(point));
    int best = -1;
    float bestDistance = 0.004;

    for (int axis = 0; axis < 3; axis++) {
        if (toBorder[axis] < bestDistance) {
            vec3 behind = point;
            behind[axis] += direction[axis] > 0.0 ? 0.01 : -0.01;
            int found = findSurface(surfaces.cells[cellIndex(ivec3(floor(behind)) & 15)], sideOf(axis, direction[axis] < 0.0));

            if (found >= 0) {
                best = found;
                bestDistance = toBorder[axis];
            }
        }
    }

    if (best >= 0) {
        return surfaces.at[best].page;
    }

    vec3 behind = point + direction * 0.002;
    vec3 inBlock = fract(behind);
    uint cell = surfaces.cells[cellIndex(ivec3(floor(behind)) & 15)];

    for (int axis = 0; axis < 3; axis++) {
        bool isPositive = direction[axis] < 0.0;
        int found = findSurface(cell, sideOf(axis, isPositive) + INSIDE);

        if (found >= 0) {
            SurfaceRecord surface = surfaces.at[found];

            if (abs((isPositive ? 1.0 - inBlock[axis] : inBlock[axis]) - surfaceDepth(surface)) < 0.01) {
                return surface.page;
            }
        }
    }

    return -1;
}

// Returns false if the ray ends at the back of something nearby
bool gather(vec3 origin, vec3 direction, inout vec3 light) {
    vec3 transmitted = vec3(1.0);
    TracedSections sections = TracedSections(u_Scene.zw);
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(u_Scene.xy), gl_RayFlagsNoneEXT, MASK_TERRAIN, origin, 0.0, direction, RAY_LENGTH);

    while (rayQueryProceedEXT(query)) {
        // only fronts have light
        if (!rayQueryGetIntersectionFrontFaceEXT(query, false)) {
            continue;
        }

        TracedSection section = sections.at[rayQueryGetIntersectionInstanceCustomIndexEXT(query, false)];
        uint primitive = uint(rayQueryGetIntersectionPrimitiveIndexEXT(query, false));
        TracedQuad quad = TracedQuads(section.quads).at[primitive >> 1];
        vec4 texel = sampleTracedQuad(quad, primitive, rayQueryGetIntersectionBarycentricsEXT(query, false));

        if (quad.tintAndKind >> 24 == KIND_CUTOUT) {
            vec3 point = origin + direction * rayQueryGetIntersectionTEXT(query, false);

            // light goes past shapes whose own isn't known
            if (texel.a >= CUTOUT_ALPHA && pageAt(point, direction, section.surfaces) >= 0) {
                rayQueryConfirmIntersectionEXT(query);
            }
        } else if (texel.a >= TRANSLUCENT_ALPHA) {
            transmitted *= mix(texel.rgb, vec3(1.0), texel.a);
        }
    }

    if (rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT) {
        return true;
    }

    float distanceToHit = rayQueryGetIntersectionTEXT(query, true);

    if (!rayQueryGetIntersectionFrontFaceEXT(query, true)) {
        return distanceToHit > COVERED_DISTANCE;
    }

    uvec2 surfaces = sections.at[rayQueryGetIntersectionInstanceCustomIndexEXT(query, true)].surfaces;
    int page = pageAt(origin + direction * distanceToHit, direction, surfaces);

    if (page >= 0) {
        light += texelFetch(u_RadianceTex, singleTexel(page), 0).rgb * transmitted;
    }

    return true;
}

// The light that gets to a point from the side that the frame faces. Of a set of total rays it sends every stride-th,
// beginning with the one at first. Returns 0 in w if something covers the point.
vec4 gatherFrom(vec3 origin, SurfaceFrame frame, vec2 shift, int first, int stride, int total) {
    vec3 light = vec3(0.0);
    int rays = 0;
    int covered = 0;

    for (int number = first; number < total; number += stride) {
        // a spiral, with more rays straight ahead than to the sides
        float outwards = fract((float(number) + 0.5) / float(total) + shift.x);
        float angle = float(number) * GOLDEN_ANGLE + shift.y * 6.2831853;
        vec2 aside = vec2(cos(angle), sin(angle)) * sqrt(outwards);
        vec3 direction = frame.u * aside.x + frame.v * aside.y + frame.normal * sqrt(max(1.0 - outwards, 1e-4));

        rays++;
        covered += gather(origin, direction, light) ? 0 : 1;
    }

    return float(covered) > float(rays) * COVERED_PART ? vec4(0.0) : vec4(light / float(rays - covered), 1.0);
}

// The same for a point of a surface, with x and y of place from 0 to 1
vec4 gatherAt(SurfaceFrame frame, vec2 place, int first, int stride, int total) {
    // the origin of the structure moves by whole sections, which are 64 steps wide
    vec2 shift = raySetShift(ivec3(round((frame.corner + frame.u * place.x + frame.v * place.y) * 4.0)) & 63);
    place = clamp(place, EDGE, 1.0 - EDGE);

    return gatherFrom(frame.corner + frame.u * place.x + frame.v * place.y + frame.normal * RAY_OFFSET, frame, shift, first, stride, total);
}
