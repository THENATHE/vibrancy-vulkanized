package com.thenathe.vibrancyvulkanized.qa;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VanillaLightMode;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the mod costs the processor and the graphics card, in several scenes and with the main settings. Scenario: timing.
 * Start it with --setting rayTracing.enabled=true and --setting globalIllumination.mode='"ray_traced"', or everything with
 * rays is left out. --prop hold=SECONDS sets how long each is measured. Writes timing.json and timing.md.
 */
public final class TimingQa implements FabricClientGameTest {
    private static final int RENDER_DISTANCE = 12;
    private static final int WARM_UP_TICKS = 60;
    private static final int HOLD_TICKS = Integer.getInteger("vibrancy.qa.hold", 7) * 20;
    /** Bounced light can follow moving water for minutes, so it isn't waited for longer. */
    private static final int LONGEST_SETTLING_TICKS = 200;
    private static final int LONGEST_LOADING_TICKS = 1200;

    private static volatile String title = "";
    private static volatile String subtitle = "";
    private static volatile String liveNumbers = "";

    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final List<String> skipped = new ArrayList<>();
    private ClientGameTestContext context;
    private TestSingleplayerContext game;
    private int step;

    private record Configuration(String name, boolean needsRays, Runnable apply) {
    }

    private record Row(String scene, String configuration, boolean settled, String state, TimingProbe.Result result) {
    }

    private static final Configuration DEFAULTS = new Configuration("Defaults (shadow maps)", false, () -> { });

    private static final List<Configuration> CONFIGURATIONS = List.of(
            new Configuration("Mod off", false, () -> VibrancySettings.enabled = false),
            DEFAULTS,
            new Configuration("Ray traced shadows", true, () -> VibrancySettings.hardwareRayTracing = true),
            new Configuration("Smooth light + Global Illumination", false, () -> {
                VibrancySettings.vanillaLight = VanillaLightMode.SMOOTH;
                VibrancySettings.globalIllumination = GlobalIllumination.ON;
            }),
            new Configuration("Global Illumination: Ray Traced", true, () -> VibrancySettings.globalIllumination = GlobalIllumination.RAY_TRACED),
            new Configuration("Faux PBR + Raking Light", false, () -> {
                VibrancySettings.fauxPbrEnabled = true;
                VibrancySettings.rakingLightEnabled = true;
            }),
            new Configuration("Everything on", true, () -> {
                VibrancySettings.hardwareRayTracing = true;
                VibrancySettings.vanillaLight = VanillaLightMode.SMOOTH;
                VibrancySettings.globalIllumination = GlobalIllumination.RAY_TRACED;
                VibrancySettings.fauxPbrEnabled = true;
                VibrancySettings.rakingLightEnabled = true;
            }),
            // shows how much the results drift while a scene is measured
            new Configuration("Defaults again", false, () -> { }));

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;

        if (!System.getProperty("vibrancy.qa.scenario", "all").equals("timing")) {
            return;
        }

        String[] size = System.getProperty("vibrancy.qa.size", "1920x1080").split("x");

        try {
            context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            checks.put("device", context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().name() + ", " + RenderSystem.getDevice().getDeviceInfo().driverInfo()));
            checks.put("ray tracing available", context.computeOnClient(client -> RayTracing.isAvailable()));
            context.runOnClient(client -> {
                // the test API sets it to 5, whatever the options file says
                client.options.renderDistance().set(RENDER_DISTANCE);
                TimingProbe.register(numbers -> liveNumbers = numbers);
                HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("vibrancy_vulkanized_clientqa", "timing"), TimingQa::drawPanel);
            });

            if (!Boolean.getBoolean("vibrancy.qa.terrainOnly")) {
                inWorld(true, () -> {
                    warmUp();
                    fewLights();
                    measureAll("A few lights");
                    manyLights();
                    measureAll("81 lights");
                    entities();
                    measureAll("Entities by day");
                });
            }

            inWorld(false, () -> {
                terrain();
                measureAll("Generated terrain by day");
            });
        } catch (Throwable problem) {
            problem.printStackTrace();
            check("finished without an exception", false, problem);
        }

        write();
    }

    /** The game crashes if a test ends with its world still open. */
    private void inWorld(boolean flat, Runnable scenes) {
        enter(flat);

        try {
            scenes.run();
        } finally {
            game.close();
        }
    }

    private void enter(boolean flat) {
        show("Loading " + (flat ? "the flat world" : "the generated world"), "");
        game = context.worldBuilder()
                .setUseConsistentSettings(flat)
                .adjustSettings(settings -> settings.setSeed("26"))
                .create();
        waitForTerrain();

        for (String command : new String[] {"gamerule advance_time false", "gamerule advance_weather false", "gamerule spawn_mobs false",
                "gamerule random_tick_speed 0", "gamemode spectator @a", "gamerule send_command_feedback false", "kill @e[type=!player]"}) {
            command(command);
        }
    }

    // scenes

    /** Lets the compiler see all of the mod before anything is measured. */
    private void warmUp() {
        manyLights();

        for (Configuration configuration : CONFIGURATIONS) {
            if (canUse(configuration)) {
                show("Warming up", configuration.name());
                apply(configuration);
                context.waitTicks(30);
            }
        }
    }

    private void fewLights() {
        clear();
        command("time set midnight");
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 6 torch");
        command("fill 2 -60 6 2 -59 6 oak_fence");
        command("setblock -2 -60 7 oak_stairs");
        command("setblock 1 -60 8 stone_brick_wall");
        command("setblock -3 -60 5 oak_leaves[persistent=true]");
        command("fill 3 -60 9 5 -59 9 iron_bars");
        command("setblock 4 -60 8 soul_torch");
        command("setblock -5 -58 9 stone");
        command("setblock -5 -59 9 lantern[hanging=true]");
        stand(0.5, -57.5, -1.5, 0, 22);
    }

    private void manyLights() {
        clear();
        command("time set midnight");

        for (int x = -24; x <= 24; x += 6) {
            for (int z = 0; z <= 48; z += 6) {
                command("setblock %d -60 %d torch".formatted(x, z));
                command("setblock %d -60 %d %s".formatted(x + 2, z + 1, (x + z) % 12 == 0 ? "oak_leaves[persistent=true]" : "stone_bricks"));
            }
        }

        stand(0.5, -50, -10.5, 0, 25);
    }

    private void entities() {
        clear();
        command("time set 3000");
        String[] animals = {"cow", "pig", "sheep", "chicken", "villager", "iron_golem"};

        for (int row = 0; row < 6; row++) {
            for (int column = 0; column < 8; column++) {
                command("summon %s %d -60 %d {NoAI:1b,Rotation:[%df,0f]}".formatted(animals[(row + column) % animals.length], column * 3 - 10, row * 3 + 4, 60 * column));
            }
        }

        for (int x = -10; x <= 10; x += 5) {
            command("setblock %d -60 2 torch".formatted(x));
            command("setblock %d -60 12 torch".formatted(x + 1));
            command("setblock %d -60 23 chest".formatted(x));
        }

        stand(0.5, -55, -4.5, 0, 25);
    }

    private void terrain() {
        command("time set 2500");
        // players start at a random place near this one, and what is in view decides the time
        BlockPos start = game.getServer().computeOnServer(server -> server.getRespawnData().pos());
        command("execute positioned %d 0 %d positioned over motion_blocking run tp @a ~ ~10 ~ 30 18".formatted(start.getX(), start.getZ()));
        context.waitTicks(40);
        waitForTerrain();

        for (int torch = 0; torch < 12; torch++) {
            command("execute at @a positioned ~%d ~ ~%d positioned over motion_blocking_no_leaves run setblock ~ ~ ~ torch keep"
                    .formatted(torch % 4 * 7 - 16, torch / 4 * 9 + 6));
        }

        context.waitTicks(60);
        waitForTerrain();
    }

    // measuring

    private void measureAll(String scene) {
        for (Configuration configuration : CONFIGURATIONS) {
            step++;

            if (!canUse(configuration)) {
                skipped.add(scene + ", " + configuration.name());
                continue;
            }

            show(configuration.name(), "%d of %d   %s   getting ready".formatted(step, CONFIGURATIONS.size() * 4, scene));
            apply(configuration);
            boolean settled = settle();
            keepServerAhead();
            context.waitTicks(WARM_UP_TICKS);
            subtitle = "%d of %d   %s   measuring".formatted(step, CONFIGURATIONS.size() * 4, scene);
            context.runOnClient(client -> TimingProbe.start(scene, configuration.name()));
            context.waitTicks(HOLD_TICKS);
            TimingProbe.Result result = context.computeOnClient(client -> TimingProbe.stop());
            String state = context.computeOnClient(client -> "%d lights drawn; %s; %s".formatted(
                    BlockLightRenderer.INSTANCE.getRendered(), AmbientLight.INSTANCE.describe(), RayTracing.describe()));
            rows.add(new Row(scene, configuration.name(), settled, state, result));
            // whatever ends the run early, what was measured stays
            write();

            if (configuration.name().equals("Everything on")) {
                context.runOnClient(client -> client.gui.hud.getChat().clearMessages(true));
                context.takeScreenshot(scene.toLowerCase(Locale.ROOT).replace(' ', '-'));
            }
        }
    }

    private boolean canUse(Configuration configuration) {
        return !configuration.needsRays() || context.computeOnClient(client -> RayTracing.isAvailable());
    }

    private void apply(Configuration configuration) {
        context.runOnClient(client -> {
            VibrancySettings.enabled = true;
            VibrancySettings.hardwareRayTracing = false;
            VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED;
            VibrancySettings.globalIllumination = GlobalIllumination.OFF;
            VibrancySettings.fauxPbrEnabled = false;
            VibrancySettings.rakingLightEnabled = false;
            configuration.apply().run();
            GpuTimer.start();
        });
    }

    private boolean settle() {
        context.waitTicks(10);

        for (int ticks = 0; ticks < LONGEST_SETTLING_TICKS; ticks++) {
            if (context.computeOnClient(TimingQa::isSettled)) {
                return true;
            }

            context.waitTicks(1);
        }

        return false;
    }

    /**
     * Tests let the client and the server tick together. If the server's ticks happen to come later than the client's, the
     * client stands still for up to 50 ms in every one of them. This moves the server's 15 ms ahead.
     */
    private void keepServerAhead() {
        game.getServer().runOnServer(server -> {
            try {
                var nextTick = MinecraftServer.class.getDeclaredField("nextTickTimeNanos");
                nextTick.setAccessible(true);
                nextTick.setLong(server, Util.getNanos() - 15_000_000);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static boolean isSettled(Minecraft client) {
        boolean usesAmbientLight = VibrancySettings.vanillaLight == VanillaLightMode.SMOOTH || VibrancySettings.globalIllumination != GlobalIllumination.OFF;
        boolean usesRays = VibrancySettings.hardwareRayTracing || VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED;
        return !VibrancySettings.enabled || (!usesAmbientLight || AmbientLight.INSTANCE.isSettled()) && (!usesRays || RayTracing.isSettled());
    }

    // the panel on screen

    private static void show(String newTitle, String newSubtitle) {
        title = newTitle;
        subtitle = newSubtitle;
        liveNumbers = "";
    }

    private static void drawPanel(GuiGraphicsExtractor graphics) {
        Font font = Minecraft.getInstance().font;
        graphics.pose().pushMatrix();
        graphics.pose().scale(1.5f, 1.5f);
        graphics.fill(4, 4, 4 + 330, 4 + 46, 0xC0000000);
        graphics.text(font, title, 10, 10, 0xFFFFD75F);
        graphics.text(font, subtitle, 10, 22, 0xFFC0C0C0);
        graphics.text(font, liveNumbers, 10, 35, 0xFFFFFFFF);
        graphics.pose().popMatrix();
    }

    // helpers

    private void clear() {
        command("kill @e[type=!player]");
        context.waitTicks(25);
        command("kill @e[type=!player]");
        command("fill -30 -60 -12 30 -53 50 air");
        command("fill -30 -52 -12 30 -48 50 air");
        command("fill -30 -61 -12 30 -61 50 grass_block");
        command("fill -8 -61 0 8 -61 14 smooth_stone");
        context.waitTicks(5);
    }

    private void command(String command) {
        game.getServer().runCommand(command);
    }

    private void stand(double x, double y, double z, float yaw, float pitch) {
        command("tp @a %s %s %s %s %s".formatted(x, y, z, yaw, pitch));
        context.waitTicks(20);
        waitForTerrain();
    }

    /** The test API waits for the corners of a square, which the server doesn't send at this distance. */
    private void waitForTerrain() {
        int steadyTicks = 0;
        int loaded = 0;

        for (int ticks = 0; ticks < LONGEST_LOADING_TICKS && steadyTicks < 20; ticks++) {
            context.waitTicks(1);
            int now = context.computeOnClient(client -> client.level.getChunkSource().getLoadedChunksCount());
            steadyTicks = now == loaded && context.computeOnClient(client -> client.levelRenderer.hasRenderedAllSections()) ? steadyTicks + 1 : 0;
            loaded = now;
        }
    }

    private void check(String name, boolean passed, Object detail) {
        checks.put(name, passed ? "ok" : "FAILED: " + detail);

        if (!passed) {
            failures.add(name + ": " + detail);
        }
    }

    private void write() {
        var gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
        Map<String, Object> timing = new LinkedHashMap<>();
        timing.put("device", checks.get("device"));
        timing.put("processors", Runtime.getRuntime().availableProcessors());
        timing.put("renderDistance", RENDER_DISTANCE);
        timing.put("secondsEach", HOLD_TICKS / 20);
        timing.put("skipped", skipped);
        timing.put("rows", rows);

        try {
            Files.writeString(Path.of("timing.json"), gson.toJson(timing));
            Files.writeString(Path.of("timing.md"), table());
            Files.writeString(Path.of("qa-result.json"), gson.toJson(Map.of("passed", failures.isEmpty(), "failures", failures, "checks", checks)));
        } catch (IOException problem) {
            throw new java.io.UncheckedIOException(problem);
        }
    }

    private String table() {
        StringBuilder text = new StringBuilder("# Processor and graphics card time\n\n");
        text.append(checks.get("device")).append(". ").append(Runtime.getRuntime().availableProcessors()).append(" processor threads, render distance ")
                .append(RENDER_DISTANCE).append(", ").append(HOLD_TICKS / 20).append(" seconds each. All times are milliseconds per frame unless noted.\n\n");
        text.append("""
                - Frame: from one frame to the next, without the 20 frames a second that run a game tick. Tests make those wait for the server, which a normal game doesn't. The mean with them is beside it.
                - 1% low: the average of the slowest 1%, also without those frames.
                - GPU: the main render pass, and in brackets that together with everything the mod does before it.
                - Mod CPU: time in the mod's render events on the render thread. With the mod off it shows what measuring costs.
                - Render thread: processor time of the whole game on that thread.
                - Background: processor time of the mod's own threads, in milliseconds per second.
                - Allocated: memory taken per frame by the mod, and in brackets by the whole render thread.

                """);
        String scene = "";

        for (Row row : rows) {
            if (!row.scene().equals(scene)) {
                scene = row.scene();
                text.append("\n## ").append(scene).append("\n\n");
                text.append("| Configuration | Frame | With ticks | 1% low | GPU | Mod CPU | Render thread | Background | Allocated |\n|---|---|---|---|---|---|---|---|---|\n");
            }

            TimingProbe.Result result = row.result();
            double background = result.backgroundCpuMsPerSecond().values().stream().mapToDouble(Double::doubleValue).sum();
            text.append("| %s%s | %.2f (%.0f fps) | %.2f | %.2f | %.2f (%.2f) | %.3f | %.2f | %.1f | %.1f KB (%.0f KB) |\n".formatted(
                    row.configuration(), row.settled() ? "" : " (still changing)", result.frameMsWithoutTicks(), 1000 / result.frameMsWithoutTicks(), result.frameMs(),
                    result.slowestPercentWithoutTicksMs(), result.gpuMainPassMs(), result.gpuWithPreparationMs(), result.modCpuMs(), result.renderThreadCpuMs(),
                    background, result.modAllocatedKb(), result.renderThreadAllocatedKb()));
        }

        if (!skipped.isEmpty()) {
            text.append("\nLeft out, as the session has no ray tracing: ").append(String.join("; ", skipped)).append(".\n");
        }

        return text.toString();
    }
}
