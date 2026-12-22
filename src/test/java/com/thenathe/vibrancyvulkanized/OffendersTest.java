package com.thenathe.vibrancyvulkanized;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thenathe.vibrancyvulkanized.compat.Offenders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OffendersTest {
    private int described;
    private int runs;
    private final Offenders<String> offenders = new Offenders<>("it is left out", owner -> {
        described++;
        return owner;
    });

    private static void fail() {
        throw new IllegalStateException();
    }

    @Test
    @DisplayName("whatever throws is left out and named once")
    void whateverThrowsIsLeftOut() {
        for (int i = 0; i < 3; i++) {
            assertFalse(offenders.guard("broken", () -> {
                runs++;
                throw new NoSuchMethodError("from another version");
            }));
        }

        assertEquals(1, runs);
        assertEquals(1, described);
        assertTrue(offenders.contains("broken"));
    }

    @Test
    @DisplayName("others go on")
    void othersGoOn() {
        offenders.guard("broken", OffendersTest::fail);
        assertTrue(offenders.guard("fine", () -> {
        }));
        assertFalse(offenders.contains("fine"));
    }

    @Test
    @DisplayName("clearing gives another chance")
    void clearingGivesAnotherChance() {
        offenders.guard("broken", OffendersTest::fail);
        offenders.clear();
        assertTrue(offenders.guard("broken", () -> {
        }));
    }

    @Test
    @DisplayName("running out of memory isn't hidden")
    void runningOutOfMemoryIsNotHidden() {
        assertThrows(OutOfMemoryError.class, () -> offenders.guard("innocent", () -> {
            throw new OutOfMemoryError();
        }));
        assertFalse(offenders.contains("innocent"));
    }
}
