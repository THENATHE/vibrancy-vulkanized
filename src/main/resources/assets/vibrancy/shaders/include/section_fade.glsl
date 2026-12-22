uniform isamplerBuffer u_SectionTimeInfo;

// Sodium fades new sections in from the fog colour, light has to appear along with them. Same as in its terrain shader.
float sectionFade(float regionAge, float regionId) {
    int builtTime = texelFetch(u_SectionTimeInfo, int(regionId) * 256 + int(_draw_id)).r;
    return builtTime < 0 ? 1.0 : clamp((regionAge - float(builtTime)) * u_FadePeriodInv, 0.0, 1.0);
}
