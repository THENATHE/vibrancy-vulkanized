package com.thenathe.vibrancyvulkanized.rt;

import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns chunk sections into quads on one background thread, with the game's own section compiler. The terrain the game
 * (or Sodium) draws is left alone: neither renderer meshes what the camera has not seen, which a shadow needs all the
 * same, and both mesh again for every light change, which a shadow does not.
 */
final class SectionMesher {
    record Result(long section, long version, SectionMesh mesh) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Vibrancy ray tracing");

    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Vibrancy section mesher");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY + 1);
        return thread;
    });
    /** Also the lock that keeps {@code closed} from being set between checking it and adding a mesh. */
    private final ArrayDeque<Result> finished = new ArrayDeque<>();
    private final SectionCompiler compiler;
    private final @Nullable SurfaceCollector surfaceCollector;
    /** Only touched on the worker. */
    private final SectionBufferBuilderPack buffers = new SectionBufferBuilderPack();
    private volatile long nanoseconds;
    private volatile int meshed;
    private volatile boolean closed;

    /** {@code collectsSurfaces} is for global illumination, shadows don't need them. */
    SectionMesher(Minecraft client, boolean collectsSurfaces) {
        this.surfaceCollector = collectsSurfaces ? new SurfaceCollector() : null;
        // No smooth lighting: it is the slowest part of meshing and only changes vertex colours.
        compiler = new SectionCompiler(false, client.options.cutoutLeaves().get(), client.getModelManager().getBlockStateModelSet(),
                client.getModelManager().getFluidStateModelSet(), client.getBlockColors());
    }

    void submit(long section, long version, RenderSectionRegion region) {
        worker.execute(() -> {
            if (closed) {
                return;
            }
            long start = System.nanoTime();
            SectionMesh mesh = mesh(section, region);
            nanoseconds += System.nanoTime() - start;
            meshed++;
            synchronized (finished) {
                if (closed) {
                    mesh.free();
                } else {
                    finished.add(new Result(section, version, mesh));
                }
            }
        });
    }

    private SectionMesh mesh(long section, RenderSectionRegion region) {
        SectionCompiler.Results results = null;
        try {
            results = compiler.compile(SectionPos.of(section), region, VertexSorting.DISTANCE_TO_ORIGIN, buffers);
            BlockPos origin = SectionPos.of(section).origin();
            if (surfaceCollector == null) {
                return SectionMesh.decode(results.renderedLayers, region, origin, null);
            }
            SectionSurfaces.Builder surfaces = new SectionSurfaces.Builder();
            SectionMesh mesh = SectionMesh.decode(results.renderedLayers, region, origin, surfaceCollector.into(surfaces));
            mesh.surfaces = surfaceCollector.complete(region, origin, surfaces);
            return mesh;
        } catch (Throwable problem) {
            // errors as well, the terrain would wait forever for a section without a result
            LOGGER.warn("Section {} casts no ray traced shadows, it could not be meshed", SectionPos.of(section), problem);
            return SectionMesh.empty();
        } finally {
            if (results != null) {
                results.release();
            }
            buffers.discardAll();
        }
    }

    List<Result> takeFinished(int limit) {
        List<Result> results = new ArrayList<>();
        synchronized (finished) {
            while (results.size() < limit && !finished.isEmpty()) {
                results.add(finished.remove());
            }
        }
        return results;
    }

    int meshed() {
        return meshed;
    }

    double averageMilliseconds() {
        return meshed == 0 ? 0.0 : nanoseconds / 1.0e6 / meshed;
    }

    /** Returns at once. What is still being meshed is thrown away by the worker, which then ends. */
    void close() {
        synchronized (finished) {
            closed = true;
            finished.forEach(result -> result.mesh().free());
            finished.clear();
        }
        if (!worker.isShutdown()) {
            worker.execute(buffers::close);
            worker.shutdown();
        }
    }
}
