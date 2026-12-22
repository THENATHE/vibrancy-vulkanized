package com.thenathe.vibrancyvulkanized.ambient

import com.mojang.logging.LogUtils
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/** Runs an [AmbientSolver] on a thread of its own. Everything here is called on the render thread. */
class AmbientWorker(sectionsY: IntRange) : AutoCloseable {
    companion object {
        private val LOGGER = LogUtils.getLogger()

        /** Results that wait to be picked up. More would only get old. */
        private const val MAX_WAITING = 64
    }

    private val tasks = ConcurrentLinkedQueue<(AmbientSolver) -> Unit>()
    private val results = ConcurrentLinkedQueue<AmbientResult>()
    private val waiting = AtomicInteger()
    private val wake = Semaphore(0)

    @Volatile
    private var isClosed = false

    /** Set if the worker had to stop. */
    @Volatile
    var failure: Throwable? = null
        private set

    /** Whether everything it was told about is worked out. */
    @Volatile
    var isIdle = false
        private set

    // for the debug screen
    @Volatile
    var solved = 0
        private set
    @Volatile
    var solveNanoseconds = 0L
        private set

    private val solver = AmbientSolver(sectionsY)
    private val thread = Thread(::run, "Vibrancy ambient light").apply {
        isDaemon = true
        priority = Thread.MIN_PRIORITY + 1
        start()
    }

    /** What [task] captures must not change any more. */
    fun submit(task: (AmbientSolver) -> Unit) {
        tasks.add(task)
        // after adding it, or the worker could look at the empty queue in between and say that it is done
        isIdle = false
        wake.release()
    }

    fun takeResult(): AmbientResult? {
        val result = results.poll() ?: return null

        if (waiting.getAndDecrement() == MAX_WAITING) {
            wake.release()
        }

        return result
    }

    private fun run() {
        try {
            while (!isClosed) {
                while (true) {
                    (tasks.poll() ?: break)(solver)
                }

                if (waiting.get() >= MAX_WAITING) {
                    wake.acquire()
                    continue
                }

                val start = System.nanoTime()
                val result = solver.step()

                if (result != null) {
                    solveNanoseconds += System.nanoTime() - start
                    solved++
                    waiting.incrementAndGet()
                    results.add(result)
                }

                if (solver.isIdle) {
                    isIdle = tasks.isEmpty()
                    wake.acquire()
                    wake.drainPermits()
                }
            }
        } catch (_: InterruptedException) {
            // closed
        } catch (problem: Throwable) {
            LOGGER.error("(Vibrancy) Ambient light stopped working", problem)
            failure = problem
        }
    }

    override fun close() {
        isClosed = true
        thread.interrupt()
    }
}
