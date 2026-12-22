layout(push_constant) uniform SkyLight {
    mat4 u_SkyMat; // from the camera's block to the shadow map
    vec4 u_Origin; // region origin relative to the camera's block, w: flags
    vec4 u_LightDir; // w: age of the region
    vec4 u_LightColor; // w: id of the region
};
