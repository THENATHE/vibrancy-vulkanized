// The surfaces of a section, see SectionSurfaces.java

struct SurfaceRecord {
    int page; // -1 if there was no room for it
    uint uvMin;
    uint uvMax;
    uint tintAndDepth; // depth: distance from the end of the block in 1/255
    uint glowAndSky;
};

layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer Surfaces {
    uint cells[4096]; // the number of the first surface of each block, and a bit for each side in the lower twelve
    SurfaceRecord at[];
};

// Where the sections around the camera are found, see TracedSurfaces.kt
struct LitSection {
    uvec2 surfaces; // 0 if there is nothing to look up
    float strength; // it fades in
    float unused;
};

layout(buffer_reference, std430, buffer_reference_align = 8) readonly buffer LitSections { LitSection at[]; };

// same as in TracedSurfaces.kt
const ivec3 LIT_SECTIONS = ivec3(16, 12, 16);

const uint SIDES = 12u;
// sides from here on are not at the end of the block
const int INSIDE = 6;
const float OUTSIDE_DEPTH = 1.0 / 64.0;

// The number of a surface in its section, or -1. Sides are in the game's order: down, up, north, south, west, east
int findSurface(uint cell, int side) {
    uint bit = 1u << uint(side);
    return (cell & bit) == 0u ? -1 : int((cell >> SIDES) + uint(bitCount(cell & (bit - 1u) & 0xFFFu)));
}

int sideOf(int axis, bool isPositive) {
    return (axis == 0 ? 4 : axis == 1 ? 0 : 2) + (isPositive ? 1 : 0);
}

int cellIndex(ivec3 cell) {
    return cell.y << 8 | cell.z << 4 | cell.x;
}

float surfaceDepth(SurfaceRecord surface) {
    return float(surface.tintAndDepth >> 24) / 255.0;
}
