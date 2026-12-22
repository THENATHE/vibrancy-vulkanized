#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:pixel_alignment.glsl>
#include <vibrancy:light_fog.glsl>
#include <vibrancy:water_mask.glsl>
#include <vibrancy:sky_light.glsl>
#include <vibrancy:sky_shadow_term.glsl>
#include <vibrancy:surface_shading.glsl>

layout(location = 0) in vec3 v_ShadowPosition;
layout(location = 1) in vec3 v_ViewPosition;
layout(location = 2) in vec2 v_TexCoord;
layout(location = 3) in vec4 v_Color;
layout(location = 4) in float v_SkyLevel;
layout(location = 5) in float v_Fade;

uniform sampler2D u_BlockTex;

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 texCoordDx = dFdx(v_TexCoord);
    vec2 texCoordDy = dFdy(v_TexCoord);
    vec3 shadowDx = dFdx(v_ShadowPosition);
    vec3 shadowDy = dFdy(v_ShadowPosition);
    vec3 normal = faceNormal(dFdx(v_ViewPosition), dFdy(v_ViewPosition), v_ViewPosition);
#ifdef SHEEN_ONLY
    float diffuse = 0.0;
#else
    float diffuse = dot(normal, u_LightDir.xyz);
#endif

    float visibility = lightFogFade(v_ViewPosition) * v_Fade;

#if defined(FAUX_PBR) || defined(RAKING_LIGHT)
    Surface surface = readSurface(v_TexCoord, texCoordDx, texCoordDy, dFdx(v_ViewPosition), dFdy(v_ViewPosition));
#endif

    fragColor = vec4(0.0);
#ifdef RAKING_LIGHT
    fragColor.a = 1.0; // what is there is multiplied by it
#endif

#ifdef TRANSLUCENT
    // seen from the other side, light shines through
    diffuse = abs(diffuse);
#endif

#ifdef FAUX_PBR
    if (v_SkyLevel <= 0.0 || visibility <= 0.0 || isInWaterMask()) {
        return;
    }

    // faces turned away from the light reflect the sky as well, but under a roof only a part of it can be seen
    vec3 toCamera = -normalize(v_ViewPosition);
    float opacity = min(textureGrad(u_BlockTex, v_TexCoord, texCoordDx, texCoordDy).a * v_Color.a * 2.0, 1.0);
    vec3 shine = skySheen(surface, normal, toCamera) * v_SkyLevel * v_SkyLevel;
    fragColor.rgb = shine * opacity * visibility;
#endif

#ifndef SHEEN_ONLY
    if (diffuse <= 0.0 || v_SkyLevel <= 0.0 || visibility <= 0.0 || isInWaterMask()) {
        return;
    }

    vec3 alignedPosition = alignPixel(vec2(textureSize(u_BlockTex, 0)), v_TexCoord, v_ShadowPosition, texCoordDx, texCoordDy, shadowDx, shadowDy);
    vec4 color = textureGrad(u_BlockTex, v_TexCoord, texCoordDx, texCoordDy) * v_Color;
#if defined(FAUX_PBR) || defined(RAKING_LIGHT)
    vec3 shadow = skyLightShadow(alignedPosition, int(u_Origin.w));

#ifdef FAUX_PBR
    if (dot(normal, u_LightDir.xyz) > 0.0) {
        shine += highlight(surface, normal, toCamera, u_LightDir.xyz, color.rgb) * shadow * v_SkyLevel * u_LightColor.rgb;
    }
#endif

#ifdef RAKING_LIGHT
    float relief = reliefOf(surface, u_LightDir.xyz, diffuse);
    diffuse = rakedDiffuse(relief, diffuse);
    float brightness = max(u_LightColor.r, max(u_LightColor.g, u_LightColor.b)) * 3.0;
    fragColor.a = rakedShade(relief, brightness * max(shadow.r, max(shadow.g, shadow.b)) * v_SkyLevel * color.a * visibility);
#endif

    fragColor.rgb = color.rgb * shadow * diffuse * v_SkyLevel * u_LightColor.rgb * color.a * visibility;
#ifdef FAUX_PBR
    fragColor.rgb += shine * opacity * visibility;
#endif
#else
    vec3 light = skyLightShadow(alignedPosition, int(u_Origin.w)) * diffuse * v_SkyLevel * u_LightColor.rgb;

    fragColor = vec4(color.rgb * light * color.a * visibility, 0.0);
#endif
#endif
}
