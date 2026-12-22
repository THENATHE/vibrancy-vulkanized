uniform sampler2D u_ShadowTex;
uniform sampler2D u_TranslucentColorTex;
uniform sampler2D u_TranslucentDepthTex;

const int FLAG_TRANSLUCENT = 2;

vec3 terrainShadow(vec3 lightToFrag, vec3 normal, float radius, float brightness, int flags) {
    ShadowMapSample location = locateInShadowMap(lightToFrag);

    if (isBehind(u_ShadowTex, location, radius)) {
        return vec3(0.0);
    }

    if ((flags & FLAG_TRANSLUCENT) != 0 && isBehind(u_TranslucentDepthTex, location, radius)) {
        vec4 tint = fetchLinear(u_TranslucentColorTex, location.texel, location.minTexel, location.maxTexel);
        return mix(tint.rgb, vec3(1.0), tint.a);
    }

    return vec3(1.0);
}
