package com.thenathe.vibrancyvulkanized.compat

import com.mojang.logging.LogUtils

/**
 * Stands between the game and parts of other mods that are run in places where only this mod does. Something that throws
 * there is left out from then on, and the log says once what it was. [consequence] ends that message.
 */
class Offenders<T : Any>(private val consequence: String, private val describe: (T) -> String) {
    private val known = HashSet<T>()

    operator fun contains(owner: T) = known.contains(owner)

    /** Runs [action], which belongs to [owner]. Returns false if it failed, or if [owner] did so before. */
    inline fun guard(owner: T, action: () -> Unit): Boolean {
        if (owner in this) {
            return false
        }

        try {
            action()
            return true
        } catch (problem: Throwable) {
            onFailure(owner, problem)
            return false
        }
    }

    @PublishedApi
    internal fun onFailure(owner: T, problem: Throwable) {
        // out of memory or worse, which is not the owner's fault
        if (problem is VirtualMachineError) {
            throw problem
        }

        known.add(owner)
        LOGGER.error("(Vibrancy) {} failed, {}", describe(owner), consequence, problem)
    }

    /** Gives all of them another chance. */
    fun clear() = known.clear()

    companion object {
        private val LOGGER = LogUtils.getLogger()
    }
}
