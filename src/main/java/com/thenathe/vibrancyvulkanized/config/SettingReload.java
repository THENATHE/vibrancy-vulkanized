package com.thenathe.vibrancyvulkanized.config;

/** What has to be loaded again before a changed setting shows. Later ones include those before them. */
public enum SettingReload {
    NONE,
    /** Meshes of all chunks. */
    CHUNKS,
    /** Textures, shaders and light data, and with them the chunks. */
    RESOURCES
}
