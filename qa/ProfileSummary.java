import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sums up the recording of the timing scenario: where the render thread and the mod spend processor time, and what the mod
 * allocates. Only counts what happened during a measurement.
 *
 * Usage: java -Xmx1G qa/ProfileSummary.java <timing.jfr> <profile.md>
 */
public class ProfileSummary {
    /** The recording keeps the name the thread had at the start. The game calls it "Render thread" later. */
    private static final String RENDER_THREAD = "main";
    private static final int ROWS = 25;

    private record Window(Instant start, Instant end, String scene, String configuration, int frames) {
        boolean contains(Instant time) {
            return !time.isBefore(start) && time.isBefore(end);
        }

        boolean isModOff() {
            return configuration.equals("Mod off");
        }
    }

    /** Milliseconds or bytes by name. */
    private static final class Totals {
        private final Map<String, Double> values = new HashMap<>();
        private double sum;

        void add(String name, double value) {
            values.merge(name, value, Double::sum);
            sum += value;
        }

        /** What is shown for each name is divided by [frames], shares are of [whole]. */
        String table(String heading, String unit, double frames, double whole, int rows) {
            StringBuilder text = new StringBuilder("| %s | %s per frame | Share |\n|---|---|---|\n".formatted(heading, unit));
            values.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(rows)
                    .forEach(entry -> text.append("| `%s` | %.2f | %.1f%% |\n".formatted(entry.getKey(), entry.getValue() / frames, 100 * entry.getValue() / whole)));
            return text.toString();
        }
    }

    public static void main(String[] args) throws IOException {
        Path recording = Path.of(args[0]);
        List<Window> windows = windows(recording);
        double frames = windows.stream().filter(window -> !window.isModOff()).mapToInt(Window::frames).sum();

        Totals renderThread = new Totals();
        Totals modSelf = new Totals();
        Totals modCallers = new Totals();
        Totals modLeaves = new Totals();
        Totals modKinds = new Totals();
        Totals mixins = new Totals();
        Totals allocationSites = new Totals();
        Totals allocatedTypes = new Totals();
        Totals allocatedKinds = new Totals();
        Totals background = new Totals();
        // both by configuration and by scene
        Map<String, Totals> groups = new LinkedHashMap<>();
        Map<String, Double> renderThreadByGroup = new HashMap<>();
        long lost = 0;
        int failed = 0;
        int samples = 0;

        try (RecordingFile file = new RecordingFile(recording)) {
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();
                String type = event.getEventType().getName();
                boolean isSample = type.equals("jdk.CPUTimeSample");

                if (type.equals("jdk.CPUTimeSamplesLost") && event.getThread("eventThread").getJavaName().equals(RENDER_THREAD)
                        && windows.stream().anyMatch(window -> window.contains(event.getStartTime()))) {
                    lost += event.getInt("lostSamples");
                }

                if (!isSample && !type.equals("jdk.ObjectAllocationSample")) {
                    continue;
                }

                Window window = windows.stream().filter(candidate -> candidate.contains(event.getStartTime())).findFirst().orElse(null);

                if (window == null) {
                    continue;
                }

                RecordedStackTrace trace = event.getStackTrace();
                String thread = event.getThread("eventThread") == null ? "" : event.getThread("eventThread").getJavaName();

                if (isSample) {
                    samples++;

                    if (trace == null || trace.getFrames().isEmpty()) {
                        failed++;
                        continue;
                    }
                }

                if (trace == null || thread == null) {
                    continue;
                }

                List<RecordedFrame> stack = trace.getFrames();
                RecordedFrame modFrame = stack.stream().filter(ProfileSummary::isMod).findFirst().orElse(null);

                if (!isSample) {
                    if (modFrame != null && thread.equals(RENDER_THREAD) && !window.isModOff()) {
                        double kilobytes = event.getLong("weight") / 1024.0;
                        allocationSites.add(name(modFrame) + ":" + modFrame.getLineNumber(), kilobytes);
                        String allocatedType = event.getClass("objectClass").getName();
                        allocatedTypes.add(allocatedType + " in " + name(modFrame), kilobytes);
                        allocatedKinds.add(allocationKind(allocatedType, stack), kilobytes);
                    }

                    continue;
                }

                double microseconds = event.getDuration("samplingPeriod").toNanos() / 1000.0;

                if (thread.startsWith("Vibrancy") && !window.isModOff()) {
                    background.add(thread + ": " + name(modFrame == null ? stack.getFirst() : modFrame), microseconds);
                }

                if (!thread.equals(RENDER_THREAD)) {
                    continue;
                }

                if (window.isModOff()) {
                    continue;
                }

                renderThreadByGroup.merge(window.scene(), microseconds, Double::sum);
                renderThreadByGroup.merge(window.configuration(), microseconds, Double::sum);

                renderThread.add(running(stack), microseconds);

                if (modFrame == null) {
                    continue;
                }

                if (isMixin(modFrame)) {
                    mixins.add(name(modFrame), microseconds);
                }

                if (isMod(stack.getFirst())) {
                    modSelf.add(name(stack.getFirst()) + ":" + stack.getFirst().getLineNumber(), microseconds);
                }

                modCallers.add(name(modFrame), microseconds);
                modLeaves.add(running(stack), microseconds);
                modKinds.add(kind(stack), microseconds);
                groups.computeIfAbsent(window.scene(), name -> new Totals()).add(name(modFrame), microseconds);
                groups.computeIfAbsent(window.configuration(), name -> new Totals()).add(name(modFrame), microseconds);
            }
        }

        StringBuilder text = new StringBuilder("# Where the time goes\n\n");
        text.append("%d processor time samples during measurements, %d of them without a usable stack, and %d more of the render thread lost. The tables leave out the measurements with the mod off. Times are microseconds per frame on average over all scenes and settings.\n".formatted(samples, failed, lost));
        text.append("\nThe render thread takes %.0f µs per frame, of which %.0f µs (%.1f%%) are the mod and what it calls.\n".formatted(
                renderThread.sum / frames, modCallers.sum / frames, 100 * modCallers.sum / renderThread.sum));

        text.append("\n## What kind of work the mod's share is\n\n").append(modKinds.table("Kind", "µs", frames, modCallers.sum, ROWS));
        text.append("\n## Render thread, by the method that was running\n\n").append(renderThread.table("Method", "µs", frames, renderThread.sum, ROWS));
        text.append("\n## The mod's methods, with the libraries and game code they call\n\n").append(modCallers.table("Method", "µs", frames, modCallers.sum, ROWS));
        text.append("\n## The mod's own code only, by line\n\n").append(modSelf.table("Line", "µs", frames, modCallers.sum, ROWS));
        text.append("\n## Below the mod, by the method that was running\n\n").append(modLeaves.table("Method", "µs", frames, modCallers.sum, ROWS));
        text.append("\n## The mod's code inside of the game's methods\n\n").append(mixins.table("Method", "µs", frames, modCallers.sum, ROWS));
        text.append("\n## The mod's own threads\n\n").append(background.table("Method", "µs", frames, background.sum, ROWS));
        text.append("\n## Allocation, by line of the mod\n\nEstimated from samples: %.1f KB per frame.\n\n".formatted(allocationSites.sum / frames));
        text.append(allocationSites.table("Line", "KB", frames, allocationSites.sum, ROWS));
        text.append("\n## Allocation, by kind\n\n").append(allocatedKinds.table("Kind", "KB", frames, allocatedKinds.sum, ROWS));
        text.append("\n## Allocation, by type\n\n").append(allocatedTypes.table("Type", "KB", frames, allocatedTypes.sum, ROWS));

        text.append("\n## By scene and by configuration\n");
        groups.forEach((group, totals) -> {
            double count = windows.stream().filter(window -> !window.isModOff() && (window.scene().equals(group) || window.configuration().equals(group)))
                    .mapToInt(Window::frames).sum();
            text.append("\n**%s**: mod %.0f µs of %.0f µs per frame\n\n".formatted(group, totals.sum / count, renderThreadByGroup.get(group) / count));
            text.append(totals.table("Method", "µs", count, totals.sum, 10));
        });

        Files.writeString(Path.of(args[1]), text);
        System.out.println(args[1]);
    }

    private static List<Window> windows(Path recording) throws IOException {
        List<Window> windows = new ArrayList<>();

        try (RecordingFile file = new RecordingFile(recording)) {
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();

                if (event.getEventType().getName().equals("vibrancy.qa.Measurement")) {
                    windows.add(new Window(event.getStartTime(), event.getEndTime(), event.getString("scene"), event.getString("configuration"), event.getInt("frames")));
                }
            }
        }

        return windows;
    }

    /** What the innermost code does. Splits up the time that is spent under the mod's methods. */
    private static String kind(List<RecordedFrame> stack) {
        String type = stack.getFirst().getMethod().getType().getName();
        String method = stack.getFirst().getMethod().getName();

        if (method.equals("valueOf") && type.startsWith("java.lang.") || type.startsWith("kotlin.jvm.internal.Ref")) {
            return "boxing";
        }

        for (RecordedFrame frame : stack) {
            String owner = frame.getMethod().getType().getName();

            if (isMod(frame)) {
                break;
            }

            if (isNative(stack.getFirst())) {
                return "graphics driver";
            }

            if (owner.startsWith("org.lwjgl") || owner.startsWith("com.mojang.renderpearl") || owner.startsWith("com.mojang.blaze3d")) {
                return "the game's graphics API, up to the driver";
            }
        }

        if (isMod(stack.getFirst())) {
            return "the mod's own code";
        }

        if (type.startsWith("kotlin.")) {
            return "Kotlin's library";
        }

        if (type.startsWith("java.util.") || type.startsWith("it.unimi.")) {
            return "collections";
        }

        if (type.startsWith("java.") || type.startsWith("jdk.") || type.startsWith("sun.")) {
            return "other Java library";
        }

        if (type.startsWith("org.joml.")) {
            return "JOML (matrices)";
        }

        return "game and Sodium code";
    }

    private static String allocationKind(String type, List<RecordedFrame> stack) {
        if (type.matches("java\\.lang\\.(Integer|Long|Float|Double|Boolean|Short|Byte|Character)")) {
            return "boxed numbers";
        }

        if (type.contains("$$Lambda")) {
            return "lambdas";
        }

        if (type.startsWith("kotlin.")) {
            return "Kotlin's own types";
        }

        if (type.equals("java.lang.String") || type.equals("[B")) {
            return "text";
        }

        // the first frame that isn't a library is the one that wanted it
        String owner = stack.stream().map(frame -> frame.getMethod().getType().getName())
                .filter(name -> !name.startsWith("java.") && !name.startsWith("jdk.") && !name.startsWith("kotlin.") && !name.startsWith("it.unimi."))
                .findFirst().orElse("");
        boolean isByMod = owner.startsWith("com.thenathe.") || owner.startsWith("net.typho.");

        if (type.startsWith("java.util.") || type.startsWith("it.unimi.") || type.equals("[Ljava.lang.Object;")) {
            return isByMod ? "lists, maps and iterators, by the mod" : "lists, maps and iterators, by the game's code";
        }

        return isByMod ? "other objects, by the mod" : "other objects, by the game's code";
    }

    private static boolean isMod(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return (type.startsWith("com.thenathe.vibrancyvulkanized") && !type.startsWith("com.thenathe.vibrancyvulkanized.qa"))
                || type.startsWith("net.typho.vibrancy") || isMixin(frame);
    }

    /** Mixins end up in the game's classes, with the mod's name in theirs. */
    private static boolean isMixin(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return frame.getMethod().getName().contains("vibrancy") && !type.startsWith("com.thenathe.") && !type.startsWith("net.typho.");
    }

    /** Calls into the driver show up as classes without a name, made by Java for each kind of call. */
    private static boolean isNative(RecordedFrame frame) {
        return frame.getMethod().getType().getName().contains("0x") && frame.getMethod().getName().equals("invoke") || frame.getType().equals("Native");
    }

    /** What was running, by the call that led to it if it is the driver. */
    private static String running(List<RecordedFrame> stack) {
        RecordedFrame first = stack.getFirst();

        if (!isNative(first)) {
            return name(first);
        }

        return stack.stream().filter(frame -> !isNative(frame) && !isGlue(frame)).findFirst().map(caller -> "driver, from " + name(caller)).orElse(name(first));
    }

    private static boolean isGlue(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return type.contains("0x") && !type.contains("$$Lambda") || type.equals("org.lwjgl.system.JNI") || type.startsWith("java.lang.invoke.") || type.startsWith("jdk.internal.");
    }

    private static String name(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethod().getName();
    }
}
