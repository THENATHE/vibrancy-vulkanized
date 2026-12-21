// Takes a depth from 1 (near) to 0 (far) times w and returns clip space z for the current backend
float reversedDepthToClip(float depth, float w) {
#ifdef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    return depth;
#else
    return depth * 2.0 - w;
#endif
}
