#include <vibrancy:clip_space.glsl>

// Block light shadow maps are six 90 degree views side by side: +X, -X, +Y, -Y, +Z, -Z.
// Depth is reversed like the game's own, 1 at the near plane and 0 at the light's radius.
const float SHADOW_FACE_SIZE = 144.0;
const float SHADOW_NEAR = 0.05;

int directionToFace(vec3 dir) {
    vec3 absDir = abs(dir);

    if (absDir.x >= absDir.y && absDir.x >= absDir.z) {
        return dir.x > 0.0 ? 0 : 1;
    } else if (absDir.y >= absDir.z) {
        return dir.y > 0.0 ? 2 : 3;
    } else {
        return dir.z > 0.0 ? 4 : 5;
    }
}

// Returns right, up and distance along the face's axis. Not mirrored, so front faces stay front faces.
vec3 directionToFaceSpace(vec3 dir, int face) {
    if (face == 0) return vec3(dir.z, dir.y, dir.x);
    if (face == 1) return vec3(-dir.z, dir.y, -dir.x);
    if (face == 2) return vec3(-dir.x, -dir.z, dir.y);
    if (face == 3) return vec3(-dir.x, dir.z, -dir.y);
    if (face == 4) return vec3(-dir.x, dir.y, dir.z);
    return vec3(dir.x, dir.y, -dir.z);
}

vec4 faceSpaceToClip(vec3 faceSpace, float radius) {
    float depth = SHADOW_NEAR * (radius - faceSpace.z) / (radius - SHADOW_NEAR);
    return vec4(faceSpace.xy, reversedDepthToClip(depth, faceSpace.z), faceSpace.z);
}

float shadowDepthToDistance(float depth, float radius) {
    return SHADOW_NEAR * radius / (depth * (radius - SHADOW_NEAR) + SHADOW_NEAR);
}

// Bilinear filtering done by hand, linear sampling of 32 bit depth is optional in Vulkan. The other positions are relative to
// origin, which is only added to whole texels. In a large texture the weights would lose digits otherwise.
vec4 fetchLinear(sampler2D map, vec2 texel, ivec2 minTexel, ivec2 maxTexel, ivec2 origin) {
    vec2 corner = texel - 0.5;
    ivec2 base = ivec2(floor(corner));
    vec2 weight = corner - vec2(base);
    ivec2 a = origin + clamp(base, minTexel, maxTexel);
    ivec2 b = origin + clamp(base + 1, minTexel, maxTexel);

    return mix(
        mix(texelFetch(map, a, 0), texelFetch(map, ivec2(b.x, a.y), 0), weight.x),
        mix(texelFetch(map, ivec2(a.x, b.y), 0), texelFetch(map, b, 0), weight.x),
        weight.y
    );
}

vec4 fetchLinear(sampler2D map, vec2 texel, ivec2 minTexel, ivec2 maxTexel) {
    return fetchLinear(map, texel, minTexel, maxTexel, ivec2(0));
}

// Takes [-1, 1], returns [-1, 1]. Gives the camera's surroundings most of the map: at a size of 4096 a block has 128 pixels
// next to the camera, 15 at a distance of 32 blocks and half a one at the edge.
vec3 skyLightFisheye(vec3 pos) {
    float power = 15.0;
    vec3 apos = abs(pos);
    return sign(pos) * (((1.0 + power) * apos) / (1.0 + power * apos));
}
