// Faux PBR (FAUX_PBR) and raking light (RAKING_LIGHT) for terrain, see SurfaceShading. Everything here is per texel of the
// block's texture, like the light it is added to.
#if defined(FAUX_PBR) || defined(RAKING_LIGHT)
const float RAKED_TILT = 2.4;
const float RAKED_HEIGHT = 0.9;
const float RAKED_LIGHT = 0.5;
const float RAKED_SHADE = 0.65;
const float RAYLEIGH = 5.0;
const float SHINY_TILT = 0.2;
const float LIGHT_SIZE = 0.2; // lights aren't points, their reflection can't be smaller than this roughness makes it
const float HIGHLIGHT_BRIGHTNESS = 2.0;
const float HIGHLIGHT_LIMIT = 1.2;

layout(std140) uniform u_SurfaceShading {
    vec4 u_SurfaceStrength; // of faux PBR and raking light
    vec4 u_SkyAbove; // w: 1 if there is a sky to reflect
    vec4 u_SkyHorizon;
    vec4 u_SkyGlow; // sunrise and sunset, w: how much of it there is
    vec4 u_SkyGlowDirection;
};

uniform sampler2D u_SurfaceTex; // see SurfaceTexels

struct Surface {
    vec3 tilt; // which way the texel leans, along the face and as long as it is steep
    float roughness;
    float height; // -1 for hollows to 1 for bumps
};

vec3 normalizeOrZero(vec3 v) {
    float size = length(v);
    return size > 1e-12 ? v / size : vec3(0.0);
}

// The derivatives are the caller's, so that this can be used after an early return
Surface readSurface(vec2 texCoord, vec2 texCoordDx, vec2 texCoordDy, vec3 posDx, vec3 posDy) {
    vec4 texel = textureGrad(u_SurfaceTex, texCoord, texCoordDx, texCoordDy) * 255.0;
    vec3 signedTexel = (texel.xyw - 128.0) / 127.0;

    // the directions of u and v on the face, whichever way the texture is turned or mirrored
    float side = texCoordDx.x * texCoordDy.y - texCoordDx.y * texCoordDy.x < 0.0 ? -1.0 : 1.0;
    vec3 alongU = normalizeOrZero(posDx * texCoordDy.y - posDy * texCoordDx.y) * side;
    vec3 alongV = normalizeOrZero(posDy * texCoordDx.x - posDx * texCoordDy.x) * side;

    // away from where it rises
    return Surface(-alongU * signedTexel.x - alongV * signedTexel.y, texel.z / 255.0, signedTexel.z);
}
#endif

#ifdef RAKING_LIGHT
// How much more, or below 0 how much less, a texel gets of light that comes from the side. The shallower the light, the more
// it catches on bumps and leaves out hollows. Coming straight at the face, it can't tell them apart.
float reliefOf(Surface surface, vec3 toLight, float diffuse) {
    float raking = 1.0 - diffuse;
    float caught = dot(surface.tilt, toLight) * raking * RAKED_TILT;
    float shaded = surface.height * raking * raking * RAKED_HEIGHT;

    // fades out before the light goes behind the face, where it would end at once
    return clamp((caught + shaded) * u_SurfaceStrength.y, -1.0, 1.0) * smoothstep(0.0, 0.08, diffuse);
}

// The cosine of the light, with the bumps turned towards it and the hollows away
float rakedDiffuse(float relief, float diffuse) {
    return max(diffuse * (1.0 + relief) + relief * RAKED_LIGHT, 0.0);
}

// The game's own light is already there and comes from everywhere. What the light doesn't reach gets darker than that, by
// blending with this. brightness is that of the light, from 0 to 1.
float rakedShade(float relief, float brightness) {
    return 1.0 - max(-relief, 0.0) * min(brightness, 1.0) * RAKED_SHADE;
}
#endif

#ifdef FAUX_PBR
// Rayleigh's criterion: whether a surface is rough depends on how far apart light from the top and the bottom of its bumps
// arrives, and that shrinks with the cosine of the angle. Seen shallow enough, everything is smooth. Returns how much so.
float smoothness(float roughness, float cosine) {
    float phase = RAYLEIGH * roughness * cosine;
    return exp(-phase * phase);
}

float fresnel(float cosine) {
    float grazing = 1.0 - clamp(cosine, 0.0, 1.0);
    float squared = grazing * grazing;
    return 0.04 + 0.96 * squared * squared * grazing;
}

// Bumps matter less where the surface counts as smooth
vec3 shinyNormal(Surface surface, vec3 normal, float cosine) {
    return normalize(normal + surface.tilt * SHINY_TILT * (1.0 - smoothness(surface.roughness, cosine)));
}

// The reflection of a light as a GGX highlight. To be multiplied by the light's colour.
vec3 highlight(Surface surface, vec3 normal, vec3 toCamera, vec3 toLight, vec3 blockColor) {
    vec3 halfway = normalize(toCamera + toLight);
    float cosine = max(dot(toCamera, halfway), 0.0);
    vec3 bumpyNormal = shinyNormal(surface, normal, cosine);
    float lightCosine = max(dot(bumpyNormal, toLight), 0.0);
    float viewCosine = max(dot(bumpyNormal, toCamera), 0.0);
    float halfCosine = max(dot(bumpyNormal, halfway), 0.0);

    float roughness = max(surface.roughness * mix(1.0, 0.35, smoothness(surface.roughness, cosine)), LIGHT_SIZE);
    float alpha = roughness * roughness;
    float spread = halfCosine * halfCosine * (alpha * alpha - 1.0) + 1.0;
    float distribution = alpha * alpha / (3.14159 * spread * spread);
    float masking = 0.5 / max(mix(2.0 * lightCosine * viewCosine, lightCosine + viewCosine, alpha), 0.05);
    // rough ground swallows most of it at any angle
    float amount = distribution * masking * fresnel(cosine) * lightCosine * mix(1.0, 0.1, surface.roughness);

    // metal colours what it reflects, and what isn't metal hardly has a highlight to show it
    float brightest = max(blockColor.r, max(blockColor.g, blockColor.b));
    vec3 tint = brightest > 0.0 ? mix(vec3(1.0), blockColor / brightest, 0.5) : vec3(1.0);
    return tint * min(amount * HIGHLIGHT_BRIGHTNESS, HIGHLIGHT_LIMIT) * u_SurfaceStrength.x;
}

// The colour of the sky that a face reflects when it is seen from a shallow angle
vec3 skySheen(Surface surface, vec3 normal, vec3 toCamera) {
    float cosine = max(dot(normal, toCamera), 0.0);
    vec3 reflected = reflect(-toCamera, shinyNormal(surface, normal, cosine));
    float up = reflected.y;

    // below the horizon there is ground, which isn't reflected
    float visible = smoothstep(-0.05, 0.15, up) * u_SkyAbove.w;

    if (visible <= 0.0) {
        return vec3(0.0);
    }

    float towardsGlow = max(dot(normalizeOrZero(vec3(reflected.x, 0.0, reflected.z)), normalizeOrZero(vec3(u_SkyGlowDirection.x, 0.0, u_SkyGlowDirection.z))), 0.0);
    vec3 sky = mix(u_SkyHorizon.rgb, u_SkyAbove.rgb, smoothstep(0.0, 0.6, up));
    sky = mix(sky, u_SkyGlow.rgb, u_SkyGlow.w * towardsGlow * towardsGlow * (1.0 - smoothstep(0.0, 0.5, up)));

    // bumps hide each other at shallow angles, rough ground never becomes a mirror
    float amount = fresnel(cosine) * smoothness(surface.roughness, cosine) * mix(0.8, 0.06, sqrt(surface.roughness));
    return sky * amount * visible * u_SurfaceStrength.x;
}
#endif
