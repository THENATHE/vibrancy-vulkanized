package com.thenathe.vibrancyvulkanized.ambient;

import com.mojang.logging.LogUtils;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.slf4j.Logger;

/** Runs an {@link AmbientSolver} on a thread of its own. Everything here is called on the render thread. */
final class AmbientWorker implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Results that wait to be picked up. More would only get old. */
    private static final int MAX_WAITING = 64;

    private final Queue<Consumer<AmbientSolver>> tasks = new ConcurrentLinkedQueue<>();
    private final Queue<AmbientResult> results = new ConcurrentLinkedQueue<>();
    private final AtomicInteger waiting = new AtomicInteger();
    private final Semaphore wake = new Semaphore(0);

    private volatile boolean isClosed;
    private volatile Throwable failure;
    private volatile boolean isIdle;

    // for the debug screen, only written by the worker's thread
    private volatile int solved;
    private volatile long solveNanoseconds;

    private final AmbientSolver solver;
    private final Thread thread;

    /** Takes the lowest and the highest section of the level, both included. */
    AmbientWorker(int minSectionY, int maxSectionY) {
        solver = new AmbientSolver(minSectionY, maxSectionY);
        thread = new Thread(this::run, "Vibrancy ambient light");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY + 1);
        thread.start();
    }

    /** What {@code task} captures must not change any more. */
    void submit(Consumer<AmbientSolver> task) {
        tasks.add(task);
        // after adding it, or the worker could look at the empty queue in between and say that it is done
        isIdle = false;
        wake.release();
    }

    /** Returns null if none is ready. */
    AmbientResult takeResult() {
        AmbientResult result = results.poll();

        if (result != null && waiting.getAndDecrement() == MAX_WAITING) {
            wake.release();
        }

        return result;
    }

    /** Set if the worker had to stop. */
    Throwable failure() {
        return failure;
    }

    /** Whether everything it was told about is worked out. */
    boolean isIdle() {
        return isIdle;
    }

    int solved() {
        return solved;
    }

    long solveNanoseconds() {
        return solveNanoseconds;
    }

    private void run() {
        try {
            while (!isClosed) {
                for (var task = tasks.poll(); task != null; task = tasks.poll()) {
                    task.accept(solver);
                }

                if (waiting.get() >= MAX_WAITING) {
                    wake.acquire();
                    continue;
                }

                long start = System.nanoTime();
                AmbientResult result = solver.step();

                if (result != null) {
                    solveNanoseconds += System.nanoTime() - start;
                    solved++;
                    waiting.incrementAndGet();
                    results.add(result);
                }

                if (solver.isIdle()) {
                    isIdle = tasks.isEmpty();
                    wake.acquire();
                    wake.drainPermits();
                }
            }
        } catch (InterruptedException _) {
            // closed
        } catch (Throwable problem) {
            LOGGER.error("(Vibrancy) Ambient light stopped working", problem);
            failure = problem;
        }
    }

    @Override
    public void close() {
        isClosed = true;
        thread.interrupt();
    }
}
