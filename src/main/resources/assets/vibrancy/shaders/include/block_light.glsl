layout(push_constant) uniform BlockLight {
    vec4 u_Origin; // terrain: region origin relative to the camera's block, w: light radius
    vec4 u_LightPosition; // terrain: relative to the region origin, entities: relative to the camera, w: flags
    vec4 u_LightColor; // w: specular strength
    vec4 u_Surface; // terrain: age and id of the region, z: specular exponent, w: row in the entity shadow maps
#ifdef SHADOW_DATA
    uvec4 u_ShadowData; // whatever the shadow provider needs, such as buffer addresses
#endif
};
