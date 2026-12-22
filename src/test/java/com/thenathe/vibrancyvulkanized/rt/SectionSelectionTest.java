package com.thenathe.vibrancyvulkanized.rt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SectionSelectionTest {
    private static final int MIN_Y = -4;
    private static final int MAX_Y = 19;
    private static final long[] NONE = {};

    private static LongSet set(long... sections) {
        return new LongOpenHashSet(sections);
    }

    @Test
    @DisplayName("a small light in the middle only needs its own section")
    void aSmallLightInTheMiddleOnlyNeedsItsOwnSection() {
        assertArrayEquals(new long[] {SectionPos.asLong(0, 0, 0)}, SectionSelection.reached(8, 8, 8, 7.5, MIN_Y, MAX_Y));
    }

    @Test
    @DisplayName("sections are found below zero")
    void sectionsAreFoundBelowZero() {
        LongSet reached = set(SectionSelection.reached(-8, -56, -8, 9, MIN_Y, MAX_Y));

        assertTrue(reached.contains(SectionPos.asLong(-1, -4, -1)));
        assertTrue(reached.contains(SectionPos.asLong(0, -4, -1)));
        assertTrue(reached.contains(SectionPos.asLong(-2, -4, -1)));
        // only its corner is within a box of that size, but not within the radius
        assertFalse(reached.contains(SectionPos.asLong(0, -3, 0)));
    }

    @Test
    @DisplayName("sections outside of the world are left out")
    void sectionsOutsideOfTheWorldAreLeftOut() {
        long[] reached = SectionSelection.reached(8, -64, 8, 16, MIN_Y, MAX_Y);

        for (long section : reached) {
            assertTrue(SectionPos.y(section) >= MIN_Y && SectionPos.y(section) <= MAX_Y);
        }
        assertTrue(reached.length > 0);
        assertEquals(0, SectionSelection.reached(8, -100, 8, 16, MIN_Y, MAX_Y).length);
    }

    @Test
    @DisplayName("lights share sections and stop at the first that does not fit")
    void lightsShareSectionsAndStopAtTheFirstThatDoesNotFit() {
        List<long[]> lights = List.of(new long[] {1, 2}, new long[] {2, 3}, new long[] {4, 5, 6}, new long[] {1});

        SectionSelection.Selection all = SectionSelection.choose(lights, 6, NONE);
        assertEquals(4, all.lights());
        assertEquals(6, all.sections().size());

        SectionSelection.Selection some = SectionSelection.choose(lights, 5, NONE);
        assertEquals(2, some.lights());
        assertEquals(set(1, 2, 3), some.sections());

        assertEquals(0, SectionSelection.choose(lights, 1, NONE).lights());
        assertEquals(0, SectionSelection.choose(List.of(), 5, NONE).lights());
    }

    @Test
    @DisplayName("what is around the camera is chosen without any light")
    void whatIsAroundTheCameraIsChosenWithoutAnyLight() {
        long[] around = SectionSelection.around(SectionPos.of(2, -4, 0), 2, 1, MIN_Y, MAX_Y);

        // one layer is below the world
        assertEquals(5 * 5 * 2, around.length);
        assertTrue(set(around).contains(SectionPos.asLong(0, -3, -2)));

        SectionSelection.Selection chosen = SectionSelection.choose(List.of(new long[] {around[0]}, new long[] {1}), 0, around);
        assertEquals(1, chosen.lights());
        assertEquals(set(around), chosen.sections());
    }
}
