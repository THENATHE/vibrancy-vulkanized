// Terrain shadows from hardware ray queries, see docs/RT-DESIGN.md. The extensions are enabled at the top of render_ray_query.fsh.
// The game can't bind the acceleration structure or storage buffers, they come in as addresses.

struct TracedQuad {
    uint uv[4];
    uint tintAndKind; // colour in the lower three bytes
};

struct TracedSection {
    uvec2 quads; // without the opaque ones
    uvec2 unused;
};

layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer TracedQuads { TracedQuad at[]; };
layout(buffer_reference, std430, buffer_reference_align = 8) readonly buffer TracedSections { TracedSection at[]; };
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer TracedLight {
    vec3 position; // relative to the origin of the structure
    float unused;
    uvec2 sections;
    uvec2 unused2;
};

// same as in SectionMesh
const uint KIND_CUTOUT = 1u;
// same as in AccelerationStructures
const uint MASK_TERRAIN = 1u;

// same as Sodium's materials, which the shadow maps go by
const float CUTOUT_ALPHA = 0.5;
const float TRANSLUCENT_ALPHA = 0.1;

// corners in the structure are rounded to 1/1024 block
const float RAY_OFFSET = 0.003;

uniform sampler2D u_TransmissionTex;

// Triangles are (0, 1, 2) and (0, 2, 3) of the quad
vec4 sampleTracedQuad(TracedQuad quad, uint primitive, vec2 barycentrics) {
    bool isSecond = (primitive & 1u) != 0u;
    vec2 a = unpackUnorm2x16(quad.uv[0]);
    vec2 b = unpackUnorm2x16(quad.uv[isSecond ? 2 : 1]);
    vec2 c = unpackUnorm2x16(quad.uv[isSecond ? 3 : 2]);
    vec4 texel = textureLod(u_TransmissionTex, a + (b - a) * barycentrics.x + (c - a) * barycentrics.y, 0.0);
    return vec4(texel.rgb * unpackUnorm4x8(quad.tintAndKind).rgb, texel.a);
}

uniform sampler2D u_ShadowTex;
uniform sampler2D u_TranslucentDepthTex;

const int FLAG_TRANSLUCENT = 2;
const int FLAG_ONLY_EDGES = 8;

// how much closer to the light something has to be than the surface, as a factor, to count as in front of it
const float MIN_GAP = 1.002;
// light that adds less than this to the screen isn't worth a ray, its shadow map can be wrong about an edge
const float FAINT = 3.0 / 255.0;
const vec2 SHADOW_MAP_SIZE = vec2(6.0, 1.0) * SHADOW_FACE_SIZE;

// Compares 4x4 texels around a point with the plane of the surface it is on. Returns how many are covered by something in
// front of it: 0 means that nothing near the point casts a shadow on it, 16 that all of it is in shadow. The least depth that
// counts as in front changes linearly across the map: limit is the one at center, where four texels meet, slope the change
// from one texel to the next. Raises nearest to the depth of what is closest to the light among it.
int countCovered(sampler2D map, vec2 center, float limit, vec2 slope, inout float nearest) {
    // in the order of textureGather
    vec4 limits = limit + vec4(slope.y - slope.x, slope.x + slope.y, slope.x - slope.y, -slope.x - slope.y) * 0.5;
    int covered = 0;

    for (int i = 0; i < 4; i++) {
        vec2 offset = vec2((i & 1) * 2 - 1, (i >> 1) * 2 - 1);
        // the map is 0 where it is empty
        vec4 depths = textureGather(map, (center + offset) / SHADOW_MAP_SIZE);
        bvec4 isCovered = greaterThan(depths, max(limits + dot(slope, offset), 0.0));
        nearest = max(nearest, max(max(depths.x, depths.y), max(depths.z, depths.w)));
        covered += int(isCovered.x) + int(isCovered.y) + int(isCovered.z) + int(isCovered.w);
    }

    return covered;
}

// Whether the shadow map leaves no doubt about a point. If so, isLit is the answer. If not, nothing that matters is closer to
// the light than clearance, as a part of the way to the point.
bool isKnownFromShadowMap(vec3 lightToFrag, vec3 normal, float radius, float brightness, int flags, out bool isLit, out float clearance) {
    int face = directionToFace(lightToFrag);
    vec3 faceSpace = directionToFaceSpace(lightToFrag, face);
    vec2 texel = (faceSpace.xy / faceSpace.z * 0.5 + 0.5) * SHADOW_FACE_SIZE;
    // stays on this face, where the texels next to it are on another
    vec2 center = clamp(floor(texel + 0.5), 2.0, SHADOW_FACE_SIZE - 2.0);

    // the inverse distance of a plane changes linearly across the map, and so does its depth
    vec3 plane = directionToFaceSpace(normal, face) / dot(normal, lightToFrag);
    float toDepth = SHADOW_NEAR / (radius - SHADOW_NEAR);
    float limit = (dot(plane, vec3(center / SHADOW_FACE_SIZE * 2.0 - 1.0, 1.0)) * MIN_GAP * radius - 1.0) * toDepth;
    vec2 slope = plane.xy * (2.0 / SHADOW_FACE_SIZE * MIN_GAP * radius * toDepth);

    center.x += float(face) * SHADOW_FACE_SIZE;
    float nearest = 0.0;
    int covered = countCovered(u_ShadowTex, center, limit, slope, nearest);
    bool isTinted = covered < 16 && (flags & FLAG_TRANSLUCENT) != 0 && countCovered(u_TranslucentDepthTex, center, limit, slope, nearest) > 0;

    clearance = shadowDepthToDistance(nearest, radius) / faceSpace.z;
    isLit = covered < 8;
    return !isTinted && (covered == 0 || covered == 16 || brightness < FAINT);
}

vec3 terrainShadow(vec3 lightToFrag, vec3 normal, float radius, float brightness, int flags) {
    bool isLit;
    float clearance = 0.0;

    if ((flags & FLAG_ONLY_EDGES) != 0 && isKnownFromShadowMap(lightToFrag, normal, radius, brightness, flags, isLit, clearance)) {
        return vec3(isLit ? 1.0 : 0.0);
    }

    TracedLight light = TracedLight(u_ShadowData.zw);
    vec3 toLight = -lightToFrag - normal * RAY_OFFSET;
    float distanceToLight = length(toLight);

    if (distanceToLight <= SHADOW_NEAR) {
        return vec3(1.0);
    }

    // with some slack, as the map only has the distance at the middle of each texel
    float rayLength = distanceToLight - max(SHADOW_NEAR, distanceToLight * clearance * 0.97 - 0.1);

    // Goes from the surface to the light. Like in a shadow map, only faces turned towards the light count, which the ray
    // meets from behind. That halves the work on closed shapes and keeps a lamp from shading itself.
    vec3 transmitted = vec3(1.0);
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(u_ShadowData.xy), gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsCullFrontFacingTrianglesEXT,
        MASK_TERRAIN, light.position - toLight, 0.0, toLight / distanceToLight, rayLength);

    // opaque quads end the ray without coming through here
    while (rayQueryProceedEXT(query)) {
        TracedSection section = TracedSections(light.sections).at[rayQueryGetIntersectionInstanceCustomIndexEXT(query, false)];
        uint primitive = uint(rayQueryGetIntersectionPrimitiveIndexEXT(query, false));
        TracedQuad quad = TracedQuads(section.quads).at[primitive >> 1];
        uint kind = quad.tintAndKind >> 24;
        vec4 texel = sampleTracedQuad(quad, primitive, rayQueryGetIntersectionBarycentricsEXT(query, false));

        if (kind == KIND_CUTOUT) {
            if (texel.a >= CUTOUT_ALPHA) {
                rayQueryConfirmIntersectionEXT(query);
            }
        } else if (texel.a >= TRANSLUCENT_ALPHA) {
            transmitted *= mix(texel.rgb, vec3(1.0), texel.a);
        }
    }

    return rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT ? transmitted : vec3(0.0);
}
