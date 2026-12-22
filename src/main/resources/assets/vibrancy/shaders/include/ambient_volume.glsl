layout(std140) uniform u_Ambient {
    vec4 u_AmbientOrigin; // the camera's block, repeating with the table, w: strength of bounced light
    vec4 u_AmbientRange; // where levels and bounced light have faded out, z: how fast they do
};

// same as in AmbientAtlas and AmbientTile
const vec3 AMBIENT_TABLE = vec3(16.0, 12.0, 16.0);
const float AMBIENT_GRID = 18.0;
const float AMBIENT_LAYERS_PER_ROW = 6.0;
const vec2 AMBIENT_TILE = vec2(108.0, 54.0);
