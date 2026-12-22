// The fragment shader of block lights. Ray queries need a newer GLSL version than anything else, which has to be in the first
// line of the file, so there are two files with this in it.
#include <sodium:globals.glsl>
#include <vibrancy:block_light.glsl>
#include <vibrancy:pixel_alignment.glsl>
#include <vibrancy:light_fog.glsl>
#include <vibrancy:water_mask.glsl>
#include <vibrancy:shadow_term.glsl>
#include <vibrancy:surface_shading.glsl>

layout(location = 0) in vec3 v_Position; // relative to the light
layout(location = 1) in vec3 v_ViewPosition; // relative to the camera
layout(location = 2) in vec2 v_TexCoord;
layout(location = 3) in vec4 v_Color;
layout(location = 4) in float v_Fade;

uniform sampler2D u_BlockTex;
uniform sampler2D u_MaterialTex;

layout(location = 0) out vec4 fragColor;

void main() {
    float lightRadius = u_Origin.w;

    vec2 texCoordDx = dFdx(v_TexCoord);
    vec2 texCoordDy = dFdy(v_TexCoord);
    vec3 positionDx = dFdx(v_ViewPosition);
    vec3 positionDy = dFdy(v_ViewPosition);

    fragColor = vec4(0.0);
#ifdef RAKING_LIGHT
    fragColor.a = 1.0; // what is there is multiplied by it
#endif

    vec3 normal = faceNormal(positionDx, positionDy, v_ViewPosition);
    float diffuse = dot(normal, normalize(-v_Position));
    float visibility = lightFogFade(v_ViewPosition) * v_Fade;
    vec3 litNormal = normal;

#ifdef TRANSLUCENT
    // seen from the other side, light shines through
    if (diffuse < 0.0) {
        diffuse = -diffuse;
        litNormal = -normal;
    }
#endif

    // one texel of slack, alignPixel can move the position by that much
    if (diffuse <= 0.0 || visibility <= 0.0 || isInWaterMask() || dot(v_Position, v_Position) > (lightRadius + 0.1) * (lightRadius + 0.1)) {
        return;
    }

    // barely in front of the surface, so that rounding can't put it behind
    vec3 position = v_Position + litNormal * 1e-3;
    vec3 alignedPosition = alignPixel(vec2(textureSize(u_BlockTex, 0)), v_TexCoord, position, texCoordDx, texCoordDy, positionDx, positionDy);
    float distanceToLight = length(alignedPosition);

    if (distanceToLight >= lightRadius) {
        return;
    }

    vec4 color = textureGrad(u_BlockTex, v_TexCoord, texCoordDx, texCoordDy) * v_Color;

    vec3 cameraToFrag = v_ViewPosition + (alignedPosition - position);

#if defined(FAUX_PBR) || defined(RAKING_LIGHT)
    Surface surface = readSurface(v_TexCoord, texCoordDx, texCoordDy, positionDx, positionDy);
    vec3 toLight = -alignedPosition / distanceToLight;
#endif
#ifdef RAKING_LIGHT
    float relief = reliefOf(surface, toLight, diffuse);
    diffuse = rakedDiffuse(relief, diffuse);
#endif

    vec3 reflected = normalize(reflect(cameraToFrag, normal)) * distanceToLight;
    float specularDistance = distance(-alignedPosition, reflected);
    float specular = 0.5 + 2.0 * exp(-specularDistance * u_Surface.z) * textureGrad(u_MaterialTex, v_TexCoord, texCoordDx, texCoordDy).r * u_LightColor.w;

    vec3 light = (1.0 - distanceToLight / lightRadius) * diffuse * specular * u_LightColor.rgb;
    fragColor = vec4(color.rgb * light * color.a * visibility, 0.0);
#ifdef RAKING_LIGHT
    fragColor.a = 1.0;
#endif

#ifdef FAUX_PBR
    // reflected by the side that is seen, however clear the block is
    if (dot(normal, toLight) > 0.0) {
        float opacity = min(color.a * 2.0, 1.0);
        vec3 shine = highlight(surface, normal, -normalize(cameraToFrag), toLight, color.rgb);
        fragColor.rgb += shine * (1.0 - distanceToLight / lightRadius) * u_LightColor.rgb * opacity * visibility;
    }
#endif

    // anything less rounds to nothing when it is added to the 8 bit colour of the screen, so its shadow can't be seen either
    float brightness = max(fragColor.r, max(fragColor.g, fragColor.b));

#ifdef RAKING_LIGHT
    float falloff = 1.0 - distanceToLight / lightRadius;
    float shade = rakedShade(relief, falloff * max(u_LightColor.r, max(u_LightColor.g, u_LightColor.b)) * color.a * visibility);
    // hollows can be too dark to count, but still have to know whether the light gets there
    brightness = max(brightness, 1.0 - shade);
#endif

    if (brightness >= 0.5 / 255.0) {
#ifdef RAKING_LIGHT
        vec3 shadow = blockLightShadow(alignedPosition, litNormal, lightRadius, brightness, int(u_LightPosition.w));
        fragColor.rgb *= shadow;
        fragColor.a = mix(1.0, shade, max(shadow.r, max(shadow.g, shadow.b)));
#else
        fragColor.rgb *= blockLightShadow(alignedPosition, litNormal, lightRadius, brightness, int(u_LightPosition.w));
#endif
    }
}
