package com.thenathe.vibrancyvulkanized.rt;

import com.thenathe.vibrancyvulkanized.render.CubeShadowProjection;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.core.SectionPos;

/** Which chunk sections have to be in the acceleration structure. Sections are packed like in {@link SectionPos#asLong}. */
final class SectionSelection {
    private SectionSelection() {
    }

    /** {@code sections} is what the first {@code lights} lights reach together. */
    record Selection(int lights, LongSet sections) {
    }

    /**
     * Every section with a point closer to the light than its {@code radius}, as nothing further away can cast a visible
     * shadow. The world goes from {@code minSectionY} up to and including {@code maxSectionY}.
     */
    static long[] reached(double x, double y, double z, double radius, int minSectionY, int maxSectionY) {
        LongArrayList reached = new LongArrayList();
        int lastX = section(x + radius);
        int lastY = Math.min(section(y + radius), maxSectionY);
        int lastZ = section(z + radius);
        for (int sectionX = section(x - radius); sectionX <= lastX; sectionX++) {
            for (int sectionY = Math.max(section(y - radius), minSectionY); sectionY <= lastY; sectionY++) {
                for (int sectionZ = section(z - radius); sectionZ <= lastZ; sectionZ++) {
                    double minX = sectionX * 16 - x;
                    double minY = sectionY * 16 - y;
                    double minZ = sectionZ * 16 - z;
                    if (CubeShadowProjection.INSTANCE.isInRadius(radius, minX, minY, minZ, minX + 16, minY + 16, minZ + 16)) {
                        reached.add(SectionPos.asLong(sectionX, sectionY, sectionZ));
                    }
                }
            }
        }
        return reached.toLongArray();
    }

    /** The sections up to {@code horizontal} and {@code vertical} sections away from {@code center}. */
    static long[] around(SectionPos center, int horizontal, int vertical, int minSectionY, int maxSectionY) {
        LongArrayList found = new LongArrayList();
        int lastY = Math.min(center.y() + vertical, maxSectionY);
        for (int y = Math.max(center.y() - vertical, minSectionY); y <= lastY; y++) {
            for (int z = center.z() - horizontal; z <= center.z() + horizontal; z++) {
                for (int x = center.x() - horizontal; x <= center.x() + horizontal; x++) {
                    found.add(SectionPos.asLong(x, y, z));
                }
            }
        }
        return found.toLongArray();
    }

    /**
     * Takes lights in the order given for as long as all of their sections fit into {@code limit}. Stops at the first that
     * doesn't fit, so that the outcome doesn't jump around as the camera moves. {@code always} are chosen no matter what and
     * don't count.
     */
    static Selection choose(List<long[]> reachedByLight, int limit, long[] always) {
        LongOpenHashSet sections = new LongOpenHashSet(always);
        for (int light = 0; light < reachedByLight.size(); light++) {
            long[] reached = reachedByLight.get(light);
            int added = 0;
            for (long section : reached) {
                if (!sections.contains(section)) {
                    added++;
                }
            }
            if (sections.size() - always.length + added > limit) {
                return new Selection(light, sections);
            }
            for (long section : reached) {
                sections.add(section);
            }
        }
        return new Selection(reachedByLight.size(), sections);
    }

    private static int section(double coordinate) {
        return (int) Math.floor(coordinate / 16);
    }
}
