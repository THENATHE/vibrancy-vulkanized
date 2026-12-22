package net.typho.vibrancy.ext;

public interface EntityRenderStateExt {
    /** -1 if the state doesn't belong to an entity in the level. */
    int vibrancy$getEntityId();

    void vibrancy$setEntityId(int id);
}
