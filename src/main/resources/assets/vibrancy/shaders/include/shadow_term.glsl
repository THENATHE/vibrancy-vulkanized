// How much of a block light reaches a point, as a colour. Terrain shadows come from a LightShadowProvider, each supplies
// vec3 terrainShadow(vec3 lightToFrag, vec3 normal, float radius, float brightness, int flags)
// and picks it with the define from LightShadowProvider.shaderDefine. Entity shadows are the same for all of them.
#include <vibrancy:shadow_map.glsl>

// the maps of all lights, one row for each
uniform sampler2D u_EntityShadowTex;
uniform sampler2D u_EntityTintTex;
uniform sampler2D u_EntityTintDepthTex;

const int FLAG_ENTITIES = 1;
const int FLAG_ENTITY_TINT = 4;

struct ShadowMapSample {
    vec2 texel;
    ivec2 minTexel;
    ivec2 maxTexel;
    float self;
};

ShadowMapSample locateInShadowMap(vec3 lightToFrag) {
    int face = directionToFace(lightToFrag);
    vec3 faceSpace = directionToFaceSpace(lightToFrag, face);
    ivec2 minTexel = ivec2(face * int(SHADOW_FACE_SIZE), 0);

    return ShadowMapSample(
        (faceSpace.xy / faceSpace.z * 0.5 + 0.5) * SHADOW_FACE_SIZE + vec2(minTexel),
        minTexel,
        minTexel + int(SHADOW_FACE_SIZE) - 1,
        faceSpace.z
    );
}

ShadowMapSample locateInEntityMaps(vec3 lightToFrag) {
    ShadowMapSample location = locateInShadowMap(lightToFrag);
    int rowStart = int(u_Surface.w) * int(SHADOW_FACE_SIZE);

    location.texel.y += float(rowStart);
    location.minTexel.y += rowStart;
    location.maxTexel.y += rowStart;
    return location;
}

bool isBehind(sampler2D map, ShadowMapSample location, float radius) {
    float occluder = shadowDepthToDistance(fetchLinear(map, location.texel, location.minTexel, location.maxTexel).r, radius);
    return location.self > occluder * 1.0005 + 1e-3;
}

#ifdef SHADOW_MAPS
#include <vibrancy:shadow_map_term.glsl>
#endif
#ifdef RAY_QUERY
#include <vibrancy:ray_query_term.glsl>
#endif

// brightness is what the light adds to the screen where nothing is in its way.
vec3 blockLightShadow(vec3 lightToFrag, vec3 normal, float radius, float brightness, int flags) {
    if ((flags & FLAG_ENTITIES) != 0 && isBehind(u_EntityShadowTex, locateInEntityMaps(lightToFrag), radius)) {
        return vec3(0.0);
    }

    vec3 light = terrainShadow(lightToFrag, normal, radius, brightness, flags);

    if ((flags & FLAG_ENTITY_TINT) != 0) {
        ShadowMapSample location = locateInEntityMaps(lightToFrag);

        if (isBehind(u_EntityTintDepthTex, location, radius)) {
            vec4 tint = fetchLinear(u_EntityTintTex, location.texel, location.minTexel, location.maxTexel);
            light *= mix(tint.rgb, vec3(1.0), tint.a);
        }
    }

    return light;
}
