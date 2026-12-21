package net.typho.vibrancy.ext;

import net.typho.vibrancy.storage.BlockLightStorage;

public interface RenderRegionExt {
    BlockLightStorage vibrancy$getBlockLightStorage();

    /**
     * Changes whenever Sodium moves or replaces any of the region's geometry. Draw lists built from the region's mesh
     * data are only valid while this stays the same.
     */
    int vibrancy$getGeometryVersion();

    /** Sodium has no callback for a section getting a new mesh, so that is reported from outside. */
    void vibrancy$onGeometryChanged();
}
