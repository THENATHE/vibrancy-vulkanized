#include <vibrancy:water_light.glsl>

// Terrain shadows from hardware ray queries, see docs/RT-DESIGN.md. The extensions are enabled at the top of render.fsh.
// The game can't bind the acceleration structure or storage buffers, they come in as addresses.

struct TracedQuad {
    uint uv[4];
    uint tintAndKind; // colour in the lower three bytes
};

struct TracedSection {
    uvec2 quads;
    uint opaqueQuads;
    uint unused;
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
const uint KIND_WATER = 3u;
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

vec3 terrainShadow(vec3 lightToFrag, vec3 normal, float radius, int flags) {
    TracedLight light = TracedLight(u_ShadowData.zw);
    vec3 toLight = -lightToFrag - normal * RAY_OFFSET;
    float distanceToLight = length(toLight);

    if (distanceToLight <= SHADOW_NEAR) {
        return vec3(1.0);
    }

    // Goes from the surface to the light. Like in a shadow map, only faces turned towards the light count, which the ray
    // meets from behind. That halves the work on closed shapes and keeps a lamp from shading itself.
    vec3 transmitted = vec3(1.0);
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(u_ShadowData.xy), gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsCullFrontFacingTrianglesEXT,
        MASK_TERRAIN, light.position - toLight, 0.0, toLight / distanceToLight, distanceToLight - SHADOW_NEAR);

    // opaque quads end the ray without coming through here
    while (rayQueryProceedEXT(query)) {
        TracedSection section = TracedSections(light.sections).at[rayQueryGetIntersectionInstanceCustomIndexEXT(query, false)];
        uint primitive = uint(rayQueryGetIntersectionPrimitiveIndexEXT(query, false));
        TracedQuad quad = TracedQuads(section.quads).at[section.opaqueQuads + (primitive >> 1)];
        uint kind = quad.tintAndKind >> 24;
        vec4 texel = sampleTracedQuad(quad, primitive, rayQueryGetIntersectionBarycentricsEXT(query, false));

        if (kind == KIND_CUTOUT) {
            if (texel.a >= CUTOUT_ALPHA) {
                rayQueryConfirmIntersectionEXT(query);
            }
        } else if (texel.a >= TRANSLUCENT_ALPHA) {
            vec3 through = mix(texel.rgb, vec3(1.0), texel.a);
            transmitted *= kind == KIND_WATER ? lightThroughWater(through) : through;
        }
    }

    return rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT ? transmitted : vec3(0.0);
}
