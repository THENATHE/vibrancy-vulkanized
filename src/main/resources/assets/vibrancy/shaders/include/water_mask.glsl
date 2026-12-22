// The game leaves out water inside of boats, there is nothing to light there
#if defined(TRANSLUCENT) && defined(TERRAIN)
uniform sampler2D WaterMaskSampler;

bool isInWaterMask() {
    return gl_FragCoord.z <= texelFetch(WaterMaskSampler, ivec2(gl_FragCoord.xy), 0).r;
}
#else
bool isInWaterMask() {
    return false;
}
#endif
