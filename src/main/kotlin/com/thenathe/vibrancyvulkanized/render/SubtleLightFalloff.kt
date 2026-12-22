package com.thenathe.vibrancyvulkanized.render

import kotlin.math.max
import kotlin.math.sqrt

/** How far subtle lights reach: they are gone two blocks away, which leaves the blocks right around them. */
object SubtleLightFalloff {
    private const val RANGE = 2f

    fun strength(x: Int, y: Int, z: Int) = max(0f, 1 - sqrt((x * x + y * y + z * z).toFloat()) / RANGE)

    private val strengths = FloatArray(27) { strength(it % 3 - 1, it / 3 % 3 - 1, it / 9 - 1) }

    /** Calls [action] with every offset that a light reaches, itself included, and how much is left of it there. */
    inline fun forEachBlock(action: (Int, Int, Int, Float) -> Unit) {
        for (index in 0 until 27) {
            action(index % 3 - 1, index / 3 % 3 - 1, index / 9 - 1, strengthAt(index))
        }
    }

    @PublishedApi
    internal fun strengthAt(index: Int) = strengths[index]
}
