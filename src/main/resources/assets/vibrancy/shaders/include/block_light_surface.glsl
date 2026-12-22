// The fragment shader of block lights. Ray queries need a newer GLSL version than anything else, which has to be in the first
// line of the file, so there are two files with this in it.
#include <sodium:globals.glsl>
#include <vibrancy:block_light.glsl>
#include <vibrancy:pixel_alignment.glsl>
#include <vibrancy:light_fog.glsl>
#include <vibrancy:water_mask.glsl>
#include <vibrancy:shadow_term.glsl>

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

    vec3 position = v_Position + litNormal * 1e-3; // TODO
    vec3 alignedPosition = alignPixel(vec2(textureSize(u_BlockTex, 0)), v_TexCoord, position, texCoordDx, texCoordDy, positionDx, positionDy);
    float distanceToLight = length(alignedPosition);

    if (distanceToLight >= lightRadius) {
        return;
    }

    vec4 color = textureGrad(u_BlockTex, v_TexCoord, texCoordDx, texCoordDy) * v_Color;

    vec3 cameraToFrag = v_ViewPosition + (alignedPosition - position);
    vec3 reflected = normalize(reflect(cameraToFrag, normal)) * distanceToLight;
    float specularDistance = distance(-alignedPosition, reflected);
    float specular = 0.5 + 2.0 * exp(-specularDistance * u_Surface.z) * textureGrad(u_MaterialTex, v_TexCoord, texCoordDx, texCoordDy).r * u_LightColor.w;

    vec3 light = (1.0 - distanceToLight / lightRadius) * diffuse * specular * u_LightColor.rgb;
    fragColor = vec4(color.rgb * light * color.a * visibility, 0.0);

    // anything less rounds to nothing when it is added to the 8 bit colour of the screen, so its shadow can't be seen either
    float brightness = max(fragColor.r, max(fragColor.g, fragColor.b));

    if (brightness >= 0.5 / 255.0) {
        fragColor.rgb *= blockLightShadow(alignedPosition, litNormal, lightRadius, brightness, int(u_LightPosition.w));
    }
}
