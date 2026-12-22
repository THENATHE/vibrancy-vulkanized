// How much of a block light is left after passing a surface of water. The colour is what any other translucent block with
// that texture would leave. Water takes only a small part of it, or lake beds would be nearly black.
const float WATER_STRENGTH = 0.2;

vec3 lightThroughWater(vec3 translucentLight) {
    return mix(vec3(1.0), translucentLight, WATER_STRENGTH);
}
