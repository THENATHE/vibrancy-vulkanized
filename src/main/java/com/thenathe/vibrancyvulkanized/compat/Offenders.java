package com.thenathe.vibrancyvulkanized.compat;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import org.slf4j.Logger;

/**
 * Stands between the game and parts of other mods that are run in places where only this mod does. Something that throws
 * there is left out from then on, and the log says once what it was.
 */
public final class Offenders<T> {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final String consequence;
    private final Function<? super T, String> describe;
    private final Set<T> known = new HashSet<>();

    /** {@code consequence} ends the message in the log, which {@code describe} starts with a name for the owner. */
    public Offenders(String consequence, Function<? super T, String> describe) {
        this.consequence = consequence;
        this.describe = describe;
    }

    public boolean contains(T owner) {
        return known.contains(owner);
    }

    /**
     * Runs {@code action}, which belongs to {@code owner}. Returns false if it failed, or if {@code owner} did so before.
     * Where creating the action each time would cost too much, {@link #contains} and {@link #onFailure} do the same.
     */
    public boolean guard(T owner, Runnable action) {
        if (contains(owner)) {
            return false;
        }

        try {
            action.run();
            return true;
        } catch (Throwable problem) {
            onFailure(owner, problem);
            return false;
        }
    }

    /** Leaves {@code owner} out from now on. Errors that aren't its fault are thrown again. */
    public void onFailure(T owner, Throwable problem) {
        // out of memory or worse
        if (problem instanceof VirtualMachineError error) {
            throw error;
        }

        known.add(owner);
        LOGGER.error("(Vibrancy) {} failed, {}", describe.apply(owner), consequence, problem);
    }

    /** Gives all of them another chance. */
    public void clear() {
        known.clear();
    }
}
