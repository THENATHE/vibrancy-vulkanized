#version 330
#extension GL_ARB_separate_shader_objects : require

#include <sodium:globals.glsl>
#include <vibrancy:pixel_alignment.glsl>
#include <vibrancy:light_fog.glsl>
#include <vibrancy:water_mask.glsl>
#include <vibrancy:sky_light.glsl>
#include <vibrancy:sky_shadow_term.glsl>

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
    float diffuse = dot(normal, u_LightDir.xyz);

    float visibility = lightFogFade(v_ViewPosition) * v_Fade;

    fragColor = vec4(0.0);

#ifdef TRANSLUCENT
    // seen from the other side, light shines through
    diffuse = abs(diffuse);
#endif

    if (diffuse <= 0.0 || v_SkyLevel <= 0.0 || visibility <= 0.0 || isInWaterMask()) {
        return;
    }

    vec3 alignedPosition = alignPixel(vec2(textureSize(u_BlockTex, 0)), v_TexCoord, v_ShadowPosition, texCoordDx, texCoordDy, shadowDx, shadowDy);
    vec4 color = textureGrad(u_BlockTex, v_TexCoord, texCoordDx, texCoordDy) * v_Color;
    vec3 light = skyLightShadow(alignedPosition, int(u_Origin.w)) * diffuse * v_SkyLevel * u_LightColor.rgb;

    fragColor = vec4(color.rgb * light * color.a * visibility, 0.0);
}
