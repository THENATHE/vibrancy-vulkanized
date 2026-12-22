package com.thenathe.vibrancyvulkanized.qa;

import com.sun.management.ThreadMXBean;
import jdk.jfr.Category;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.Identifier;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * What a frame costs the processor. The mod does its work for a frame in listeners of render events, so listeners before
 * and after its own measure it without anything in the mod. The few small mixins it has elsewhere are only in the
 * recording. Everything here is called on the render thread.
 */
final class TimingProbe {
    /** Where the mod is called from in a frame. */
    enum EntryPoint {
        EXTRACT_ENTITIES("collect entities"),
        PREPARE("prepare, shadow maps"),
        OPAQUE_TERRAIN("light solid terrain"),
        SOLID_FEATURES("light entities"),
        TRANSLUCENT_FEATURES("light translucent entities"),
        TRANSLUCENT_TERRAIN("light translucent terrain"),
        END("end of frame");

        final String label;

        EntryPoint(String label) {
            this.label = label;
        }
    }

    /** Marks what is measured in the recording, so that nothing in between is counted. */
    @Name("vibrancy.qa.Measurement")
    @Label("Measurement")
    @Category("Vibrancy QA")
    @StackTrace(false)
    static final class Measurement extends jdk.jfr.Event {
        @Label("Scene")
        String scene;
        @Label("Configuration")
        String configuration;
        @Label("Frames")
        int frames;
    }

    record Result(int frames, double seconds, double frameMs, double medianMs, double slowestPercentMs, double slowestPercentWithoutTicksMs,
                  double frameMsWithoutTicks, double gpuMainPassMs, double gpuWithPreparationMs, double modCpuMs,
                  Map<String, Double> modCpuMsByEntryPoint, double renderThreadCpuMs, Map<String, Double> backgroundCpuMsPerSecond,
                  double modAllocatedKb, double renderThreadAllocatedKb) {
    }

    private static final long LIVE_INTERVAL = 500_000_000;
    private static final EntryPoint[] ENTRY_POINTS = EntryPoint.values();
    private static final Identifier BEFORE = Identifier.fromNamespaceAndPath("vibrancy_vulkanized_clientqa", "timing_before");
    private static final Identifier AFTER = Identifier.fromNamespaceAndPath("vibrancy_vulkanized_clientqa", "timing_after");
    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    private static final long[] nanoseconds = new long[ENTRY_POINTS.length];
    private static final long[] allocated = new long[ENTRY_POINTS.length];
    private static long[] frameTimes = new long[1 << 14];
    private static boolean[] hadTick = new boolean[1 << 14];
    private static int frames;
    private static boolean ticked;
    private static long lastFrame;
    private static long scopeStart;
    private static long scopeAllocated;

    private static long measurementStart;
    private static long renderThreadCpu;
    private static long renderThreadAllocated;
    private static Map<Long, Long> backgroundCpu = Map.of();
    private static Measurement measurement;

    private static Consumer<String> live;
    private static long liveStart;
    private static int liveFrames;
    private static long liveFrameTime;
    private static int liveSteadyFrames;
    private static long liveNanoseconds;

    private TimingProbe() {
    }

    /** Only for the scenario that needs it, others are measured without these listeners. */
    static void register(Consumer<String> liveNumbers) {
        live = liveNumbers;
        ClientTickEvents.END_CLIENT_TICK.register(client -> ticked = true);

        order(LevelExtractionEvents.END_EXTRACTION);
        LevelExtractionEvents.END_EXTRACTION.register(BEFORE, context -> begin());
        LevelExtractionEvents.END_EXTRACTION.register(AFTER, context -> end(EntryPoint.EXTRACT_ENTITIES));

        order(LevelRenderEvents.BEFORE_RENDER_PASS);
        LevelRenderEvents.BEFORE_RENDER_PASS.addPhaseOrdering(GpuTimer.BEFORE_THE_MOD, BEFORE);
        LevelRenderEvents.BEFORE_RENDER_PASS.register(BEFORE, context -> {
            nextFrame();
            begin();
        });
        LevelRenderEvents.BEFORE_RENDER_PASS.register(AFTER, context -> end(EntryPoint.PREPARE));

        order(LevelRenderEvents.AFTER_OPAQUE_TERRAIN);
        LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register(BEFORE, context -> begin());
        LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register(AFTER, context -> end(EntryPoint.OPAQUE_TERRAIN));

        order(LevelRenderEvents.AFTER_SOLID_FEATURES);
        LevelRenderEvents.AFTER_SOLID_FEATURES.register(BEFORE, context -> begin());
        LevelRenderEvents.AFTER_SOLID_FEATURES.register(AFTER, context -> end(EntryPoint.SOLID_FEATURES));

        order(LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES);
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(BEFORE, context -> begin());
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(AFTER, context -> end(EntryPoint.TRANSLUCENT_FEATURES));

        order(LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN);
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(BEFORE, context -> begin());
        LevelRenderEvents.AFTER_TRANSLUCENT_TERRAIN.register(AFTER, context -> end(EntryPoint.TRANSLUCENT_TERRAIN));

        order(LevelRenderEvents.AFTER_RENDER_PASS);
        LevelRenderEvents.AFTER_RENDER_PASS.register(BEFORE, context -> begin());
        LevelRenderEvents.AFTER_RENDER_PASS.register(AFTER, context -> end(EntryPoint.END));
    }

    private static void order(Event<?> event) {
        event.addPhaseOrdering(BEFORE, Event.DEFAULT_PHASE);
        event.addPhaseOrdering(Event.DEFAULT_PHASE, AFTER);
    }

    private static void begin() {
        scopeAllocated = THREADS.getCurrentThreadAllocatedBytes();
        scopeStart = System.nanoTime();
    }

    private static void end(EntryPoint entryPoint) {
        long duration = System.nanoTime() - scopeStart;
        nanoseconds[entryPoint.ordinal()] += duration;
        allocated[entryPoint.ordinal()] += THREADS.getCurrentThreadAllocatedBytes() - scopeAllocated;
        liveNanoseconds += duration;
    }

    private static void nextFrame() {
        long now = System.nanoTime();

        if (frames == frameTimes.length) {
            frameTimes = Arrays.copyOf(frameTimes, frames * 2);
            hadTick = Arrays.copyOf(hadTick, frames * 2);
        }

        frameTimes[frames] = now - lastFrame;
        hadTick[frames] = ticked;

        if (!ticked) {
            liveFrameTime += now - lastFrame;
            liveSteadyFrames++;
        }

        frames++;
        ticked = false;
        lastFrame = now;
        liveFrames++;

        if (now - liveStart >= LIVE_INTERVAL && liveSteadyFrames > 0) {
            double frame = liveFrameTime / 1e6 / liveSteadyFrames;
            live.accept("frame %.2f ms (%.0f fps)   GPU %.2f ms   mod CPU %.3f ms".formatted(frame, 1000 / frame, GpuTimer.recent(), liveNanoseconds / 1e6 / liveFrames));
            liveStart = now;
            liveFrames = 0;
            liveFrameTime = 0;
            liveSteadyFrames = 0;
            liveNanoseconds = 0;
        }
    }

    static void start(String scene, String configuration) {
        measurement = new Measurement();
        measurement.scene = scene;
        measurement.configuration = configuration;
        measurement.begin();
        GpuTimer.start();
        backgroundCpu = backgroundCpu();
        Arrays.fill(nanoseconds, 0);
        Arrays.fill(allocated, 0);
        frames = 0;
        ticked = false;
        renderThreadAllocated = THREADS.getCurrentThreadAllocatedBytes();
        renderThreadCpu = THREADS.getCurrentThreadCpuTime();
        measurementStart = System.nanoTime();
        lastFrame = measurementStart;
    }

    static Result stop() {
        long duration = System.nanoTime() - measurementStart;
        long cpu = THREADS.getCurrentThreadCpuTime() - renderThreadCpu;
        long totalAllocated = THREADS.getCurrentThreadAllocatedBytes() - renderThreadAllocated;
        double gpuMainPass = GpuTimer.stop();
        measurement.frames = frames;
        measurement.commit();

        Map<String, Double> background = new TreeMap<>();
        backgroundCpu().forEach((id, time) -> {
            ThreadInfo thread = THREADS.getThreadInfo(id);

            if (thread != null) {
                background.merge(thread.getThreadName(), (time - backgroundCpu.getOrDefault(id, 0L)) / 1e6 / (duration / 1e9), Double::sum);
            }
        });

        Map<String, Double> byEntryPoint = new LinkedHashMap<>();

        for (EntryPoint entryPoint : ENTRY_POINTS) {
            byEntryPoint.put(entryPoint.label, nanoseconds[entryPoint.ordinal()] / 1e6 / frames);
        }

        // the first is cut off by the start
        long[] all = Arrays.copyOfRange(frameTimes, 1, frames);
        long[] withoutTicks = withoutTicks();
        return new Result(frames, duration / 1e9, average(all, 0), median(all), slowestPercent(all), slowestPercent(withoutTicks), average(withoutTicks, 0),
                gpuMainPass, GpuTimer.withPreparation(), Arrays.stream(nanoseconds).sum() / 1e6 / frames, byEntryPoint, cpu / 1e6 / frames, background,
                Arrays.stream(allocated).sum() / 1024.0 / frames, totalAllocated / 1024.0 / frames);
    }

    /** The mod names all its threads. */
    private static Map<Long, Long> backgroundCpu() {
        Map<Long, Long> times = new HashMap<>();

        for (ThreadInfo thread : THREADS.getThreadInfo(THREADS.getAllThreadIds())) {
            if (thread != null && thread.getThreadName().startsWith("Vibrancy")) {
                times.put(thread.getThreadId(), THREADS.getThreadCpuTime(thread.getThreadId()));
            }
        }

        return times;
    }

    /** Client game tests make the client wait for the server in every tick, which a normal game doesn't. */
    private static long[] withoutTicks() {
        long[] times = new long[frames];
        int count = 0;

        for (int i = 1; i < frames; i++) {
            if (!hadTick[i]) {
                times[count++] = frameTimes[i];
            }
        }

        return Arrays.copyOf(times, count);
    }

    private static double median(long[] times) {
        long[] sorted = times.clone();
        Arrays.sort(sorted);
        return sorted.length == 0 ? Double.NaN : sorted[sorted.length / 2] / 1e6;
    }

    /** The average of the slowest 1% of frames, what "1% low" is as a frame time. */
    private static double slowestPercent(long[] times) {
        long[] sorted = times.clone();
        Arrays.sort(sorted);
        return average(sorted, sorted.length - Math.max(1, sorted.length / 100));
    }

    private static double average(long[] times, int from) {
        return Arrays.stream(times).skip(Math.max(0, from)).average().orElse(Double.NaN) / 1e6;
    }
}
