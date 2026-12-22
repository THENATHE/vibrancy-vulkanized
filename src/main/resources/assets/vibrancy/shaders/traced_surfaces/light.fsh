#version 460
#extension GL_EXT_ray_query : require
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require

// The colour of a surface, and what it sends back of the light that lamps and the sun shine on it
#include <vibrancy:traced_terrain.glsl>
#include <vibrancy:traced_surfaces.glsl>
#include <vibrancy:traced_pages.glsl>

uniform sampler2D u_BlockTex;

layout(location = 0) flat in int v_Job;

layout(location = 0) out vec4 o_Direct;
layout(location = 1) out vec4 o_Albedo;

const int TEXTURE_TAPS = 4;
// same as in AmbientSolver: how bright a lamp makes a surface right next to it
const float LAMP_GAIN = 0.5;
const float GLOW_GAIN = 0.5;
const float SUN_RAY_LENGTH = 96.0;

vec3 averageColor(SurfaceRecord surface) {
    vec2 uvMin = unpackUnorm2x16(surface.uvMin);
    vec2 uvMax = unpackUnorm2x16(surface.uvMax);
    vec4 sum = vec4(0.0);

    for (int i = 0; i < TEXTURE_TAPS * TEXTURE_TAPS; i++) {
        vec2 place = (vec2(i % TEXTURE_TAPS, i / TEXTURE_TAPS) + 0.5) / float(TEXTURE_TAPS);
        vec4 texel = textureLod(u_BlockTex, mix(uvMin, uvMax, place), 0.0);

        if (texel.a >= 0.1) {
            sum += vec4(texel.rgb, 1.0);
        }
    }

    return sum.rgb / max(sum.a, 1.0) * unpackUnorm4x8(surface.tintAndDepth).rgb;
}

vec3 lampLight(Lamp lamp, SurfaceFrame frame) {
    vec3 light = vec3(0.0);

    for (int i = 0; i < LAMP_RAYS; i++) {
        vec3 point = frame.corner + frame.u * (0.25 + 0.5 * float(i & 1)) + frame.v * (0.25 + 0.5 * float(i >> 1)) + frame.normal * RAY_OFFSET;
        vec3 toLamp = lamp.position - point;
        float distanceToLamp = length(toLamp);
        float strength = (1.0 - distanceToLamp / lamp.radius) * dot(toLamp, frame.normal) / max(distanceToLamp, 1e-3);

        if (strength > 0.0) {
            light += lightAlongRay(u_Scene.xy, u_Scene.zw, MASK_TERRAIN, point, toLamp / distanceToLamp, distanceToLamp) * strength;
        }
    }

    return light * lamp.color * (LAMP_GAIN / float(LAMP_RAYS));
}

vec3 sunLight(SurfaceFrame frame, float sky) {
    float strength = dot(u_SunDirection.xyz, frame.normal) * sky;

    if (strength <= 0.0 || u_SunColor.rgb == vec3(0.0)) {
        return vec3(0.0);
    }

    vec3 light = vec3(0.0);

    for (int i = 0; i < SUN_RAYS; i++) {
        // points of a grid that is turned a little, so that no two are in the same row
        vec2 place = (vec2(i, (i * 7) % SUN_RAYS) + 0.5) / float(SUN_RAYS);
        vec3 point = frame.corner + frame.u * place.x + frame.v * place.y + frame.normal * RAY_OFFSET;
        light += lightAlongRay(u_Scene.xy, u_Scene.zw, MASK_TERRAIN, point, u_SunDirection.xyz, SUN_RAY_LENGTH);
    }

    return light * u_SunColor.rgb * (strength / float(SUN_RAYS));
}

void main() {
    Job job = Jobs(u_Work.xy).at[v_Job];

    if (job.rays == 0) {
        o_Direct = vec4(0.0);
        o_Albedo = vec4(0.0);
        return;
    }

    SurfaceRecord surface = Surfaces(job.surfaces).at[job.index];
    SurfaceFrame frame = surfaceFrame(job);
    vec4 glowAndSky = unpackUnorm4x8(surface.glowAndSky);

    vec3 light = sunLight(frame, float(surface.glowAndSky >> 24) / 15.0);
    int firstLamp = int(job.lamps >> 8);
    int lamps = int(job.lamps & 0xFFu);

    for (int i = 0; i < lamps; i++) {
        light += lampLight(Lamps(u_Work.zw).at[firstLamp + i], frame);
    }

    vec3 albedo = averageColor(surface);
    o_Direct = vec4(light * albedo + glowAndSky.bgr * (GLOW_GAIN * u_SunColor.w), 1.0);
    o_Albedo = vec4(albedo, 1.0);
}
