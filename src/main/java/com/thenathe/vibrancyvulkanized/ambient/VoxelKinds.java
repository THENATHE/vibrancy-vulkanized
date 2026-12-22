package com.thenathe.vibrancyvulkanized.ambient;

import it.unimi.dsi.fastutil.objects.Object2CharOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Numbers for all kinds in use. There are far fewer of them than block states. Only used by one thread. */
final class VoxelKinds {
    static final char AIR = '\0';

    private final Object2CharOpenHashMap<VoxelKind> ids = new Object2CharOpenHashMap<>();
    private final List<VoxelKind> kinds = new ArrayList<>();

    // by number, replaced by larger ones when they are full
    private byte[] closedToLight = new byte[256];
    private byte[] closedToRays = new byte[256];
    private byte[] dampening = new byte[256];
    private byte[] emission = new byte[256];

    VoxelKinds() {
        idOf(VoxelKind.AIR);
    }

    char idOf(VoxelKind kind) {
        if (ids.containsKey(kind)) {
            return ids.getChar(kind);
        }

        int index = kinds.size();

        if (index > Character.MAX_VALUE) {
            throw new IllegalStateException("Too many kinds of blocks");
        }

        if (index == closedToLight.length) {
            closedToLight = Arrays.copyOf(closedToLight, index * 2);
            closedToRays = Arrays.copyOf(closedToRays, index * 2);
            dampening = Arrays.copyOf(dampening, index * 2);
            emission = Arrays.copyOf(emission, index * 2);
        }

        kinds.add(kind);
        closedToLight[index] = (byte) kind.closedToLight();
        closedToRays[index] = (byte) (kind.closedToRays() | (kind.tint() != VoxelKind.NO_TINT ? VoxelGrid.TINTED : 0));
        dampening[index] = (byte) kind.dampening();
        emission[index] = (byte) kind.emission();
        ids.put(kind, (char) index);
        return (char) index;
    }

    VoxelKind get(char id) {
        return kinds.get(id);
    }

    byte[] closedToLight() {
        return closedToLight;
    }

    /** Has {@link VoxelGrid#TINTED} set for kinds with a tint. */
    byte[] closedToRays() {
        return closedToRays;
    }

    int dampeningOf(char id) {
        return dampening[id];
    }

    int emissionOf(char id) {
        return emission[id];
    }
}
