#include <sodium:fog.glsl>

// Light is added on top of terrain that already has fog, so it has to fade out by the same amount. Like Sodium's terrain
// shader this ignores the fog colour's alpha.
float lightFogFade(vec3 viewPosition) {
    vec2 fragDistance = getFragDistance(viewPosition);
    return 1.0 - total_fog_value(fragDistance.y, fragDistance.x, u_EnvironmentFog.x, u_EnvironmentFog.y, u_RenderFog.x, u_RenderFog.y);
}
