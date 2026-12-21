// Moves pos to where the centre of the texel under it is. The derivatives are the caller's, so that this can be used
// after an early return.
vec3 alignPixel(vec2 textureSize, vec2 texCoord, vec3 pos, vec2 texCoordDx, vec2 texCoordDy, vec3 posDx, vec3 posDy) {
    vec2 texelPos = texCoord * textureSize;
    vec2 d = (floor(texelPos) + 0.5 - texelPos) / textureSize;

    float det = texCoordDx.x * texCoordDy.y - texCoordDx.y * texCoordDy.x;

    // faces seen edge on, or with the whole texture in one pixel
    if (abs(det) < 1e-16) {
        return pos;
    }

    float a = (d.x * texCoordDy.y - d.y * texCoordDy.x) / det;
    float b = (-d.x * texCoordDx.y + d.y * texCoordDx.x) / det;

    return pos + posDx * a + posDy * b;
}

// The normal of the triangle being drawn, pointing towards the camera
vec3 faceNormal(vec3 viewPositionDx, vec3 viewPositionDy, vec3 viewPosition) {
    vec3 normal = normalize(cross(viewPositionDx, viewPositionDy));
    return dot(normal, viewPosition) > 0.0 ? -normal : normal;
}
