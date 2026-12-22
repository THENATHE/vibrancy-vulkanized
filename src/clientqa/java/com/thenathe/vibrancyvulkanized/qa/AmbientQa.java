package com.thenathe.vibrancyvulkanized.qa;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VanillaLightMode;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.typho.vibrancy.SkyLight;
import net.minecraft.client.renderer.GameRenderer;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Smooth vanilla light and global illumination. Scenarios: ambient (scenes with both off and on), ambient-default (scenes
 * with both off, which also runs with a jar from before they existed), ambient-bench (frame times),
 * ambient-terrain (generated terrain), ambient-traced (global illumination with rays, or
 * without if they aren't available), ambient-traced-entities (only the entities of that),
 * ambient-traced-bench (what rays cost, at rest and while they have work), ambient-traced-terrain (the same and pictures in
 * generated terrain).
 */
public final class AmbientQa implements FabricClientGameTest {
    private static long frames;
    private static long lastFrame;
    private static final List<Long> frameTimes = new ArrayList<>();
    private static boolean isRunning;

    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestSingleplayerContext game;

    static {
        LevelRenderEvents.AFTER_RENDER_PASS.register(c -> {
            long now = System.nanoTime();
            frameTimes.add(now - lastFrame);
            lastFrame = now;
            frames++;
        });
        // the game's block light flickers at random, pictures could never be the same
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (isRunning) {
                try {
                    var extractor = GameRenderer.class.getDeclaredField("lightmapRenderStateExtractor");
                    var flicker = extractor.getType().getDeclaredField("blockLightFlicker");
                    extractor.setAccessible(true);
                    flicker.setAccessible(true);
                    flicker.setFloat(extractor.get(client.gameRenderer), 0);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        });
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        String scenario = System.getProperty("vibrancy.qa.scenario", "all");

        if (!scenario.startsWith("ambient")) {
            return;
        }

        isRunning = true;
        String[] size = System.getProperty("vibrancy.qa.size", "854x480").split("x");

        try {
            context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            checks.put("device", context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().toString()));
            game = context.worldBuilder().setUseConsistentSettings(!scenario.contains("terrain")).adjustSettings(settings -> settings.setSeed("26")).create();
            game.getConnection().waitForChunksRender();
            command("gamerule advance_time false");
            command("gamerule advance_weather false");
            command("gamerule spawn_mobs false");
            command("gamerule random_tick_speed 0");
            command("gamerule send_command_feedback false");
            command("gamemode spectator @a");
            context.runOnClient(client -> client.options.vignette().set(false));

            switch (scenario) {
                case "ambient-default" -> untouched();
                case "ambient-bench" -> bench();
                case "ambient-terrain" -> terrain();
                case "ambient-traced" -> traced();
                case "ambient-traced-bench" -> tracedBench();
                case "ambient-traced-terrain" -> tracedTerrain();
                case "ambient-traced-entities" -> colouredEntities();
                default -> {
                    smoothLight();
                    aroundCorner();
                    doorway();
                    sealedRoom();
                    changes();
                    entities();
                    glassAndWater();
                    description();
                }
            }

            game.close();
        } catch (Throwable problem) {
            problem.printStackTrace();
            check("finished without an exception", false, problem);
        }

        write();
    }

    // scenes

    private void torchRoom() {
        clear();
        command("time set midnight");
        command("fill -8 -61 0 8 -55 16 stone_bricks");
        command("fill -7 -61 1 7 -61 15 oak_planks");
        command("fill -7 -60 1 7 -57 15 air");
        command("setblock -4 -60 12 torch");
        command("setblock 5 -58 7 wall_torch[facing=west]");
        command("fill 6 -58 7 7 -58 7 stone_bricks");
        command("fill 1 -60 9 1 -58 9 oak_log");
        command("setblock -6 -60 5 chest");
        command("fill 3 -60 13 5 -60 14 crafting_table");
        stand(4.5, -58.6, 1.8, 25, 16);
    }

    private void cave() {
        clear();
        command("time set midnight");
        command("fill -20 -61 0 20 -50 40 stone");
        int[][] hollows = {{0, -60, 6, 4}, {-4, -59, 12, 5}, {3, -60, 17, 5}, {9, -58, 21, 5}, {0, -60, 25, 6}, {-9, -60, 20, 5}, {-1, -56, 18, 4}};

        for (int[] hollow : hollows) {
            int radius = hollow[3];

            for (int y = -radius; y <= radius; y++) {
                int width = (int) Math.round(Math.sqrt(radius * radius - y * y));
                int narrow = (int) Math.round(width * 0.6);
                int top = hollow[1] + y;

                if (top > -61 && top < -50) {
                    command("fill %d %d %d %d %d %d air".formatted(hollow[0] - width, top, hollow[2] - narrow, hollow[0] + width, top, hollow[2] + narrow));
                    command("fill %d %d %d %d %d %d air".formatted(hollow[0] - narrow, top, hollow[2] - width, hollow[0] + narrow, top, hollow[2] + width));
                }
            }
        }

        command("setblock -4 -60 14 torch");
        command("setblock 5 -60 20 torch");
        command("setblock -8 -60 21 torch");
        stand(0.5, -57.6, 5.5, 0, 12);
    }

    /** A corridor that turns, with coloured lamps in the part that can't be seen from its end. */
    private void corridor() {
        clear();
        command("time set midnight");
        command("fill -8 -61 0 16 -55 20 white_concrete");
        command("fill -2 -60 1 2 -57 18 air");
        command("fill 3 -60 13 14 -57 18 air");
        command("fill 6 -60 13 14 -57 13 orange_concrete");
        command("setblock 7 -59 15 soul_lantern");
        stand(0.5, -58.4, 2, -8, 8);
    }

    private void sunlitRoom() {
        clear();
        command("time set 2500");
        command("fill -8 -61 0 8 -54 18 white_concrete");
        command("fill -7 -61 1 7 -61 17 oak_planks");
        command("fill -7 -60 1 7 -56 17 air");
        command("fill 7 -60 12 7 -56 17 red_concrete");
        command("fill -7 -60 13 -7 -56 17 lime_concrete");
        command("fill 8 -60 7 8 -57 10 air");
        stand(-3, -58, 1.6, -30, 8);
    }

    // scenarios

    private void smoothLight() {
        lights(false);
        torchRoom();
        smoothPictures("room");
        cave();
        smoothPictures("cave");
        lights(true);
        torchRoom();
        smoothPictures("room-all-lights");
        cave();
        smoothPictures("cave-all-lights");

        // a garden at night and by day, where nothing is closed
        clear();
        command("time set midnight");
        command("setblock 0 -60 6 torch");
        command("fill 3 -60 9 8 -57 9 stone_bricks");
        command("setblock 5 -60 7 glowstone");
        stand(0.5, -55.5, -2.5, 0, 35);
        smoothPictures("outside-night");
        command("fill -8 -56 2 8 -56 14 oak_planks");
        command("time set noon");
        stand(0.5, -58.4, -3.5, 0, 5);
        smoothPictures("outside-day");
        int level = context.computeOnClient(client -> client.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, new net.minecraft.core.BlockPos(0, -60, 7)));
        check("the light level itself is unchanged", level == 13, level);
    }

    private void smoothPictures(String name) {
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        byte[] before = still(name + "-vanilla");
        set(VanillaLightMode.SMOOTH, GlobalIllumination.OFF);
        still(name + "-smooth");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        check("nothing is left of smooth light, " + name, Arrays.equals(before, still(name + "-vanilla-again")), "pictures differ");
    }

    private void bouncePictures(String name) {
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        byte[] before = still(name + "-off");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        still(name + "-on");
        set(VanillaLightMode.SMOOTH, GlobalIllumination.ON);
        still(name + "-on-smooth");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        check("nothing is left of global illumination, " + name, Arrays.equals(before, still(name + "-off-again")), "pictures differ");
    }

    private void aroundCorner() {
        corridor();
        bouncePictures("corner");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        byte[] on = still("corner-on-again");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        byte[] traced = still("corner-ray-traced");

        if (!context.computeOnClient(client -> RayTracing.isAvailable())) {
            check("Ray Traced falls back to On", Arrays.equals(on, traced), "pictures differ");
        }

        torchRoom();
        bouncePictures("room-bounce");
        cave();
        bouncePictures("cave-bounce");
    }

    private void doorway() {
        sunlitRoom();
        bouncePictures("doorway");
        clear();
        command("time set 2500");
        command("fill -6 -60 10 -6 -56 14 red_concrete");
        command("fill -5 -60 14 2 -56 14 white_concrete");
        command("fill 4 -60 8 8 -57 8 stone_bricks");
        command("fill 4 -57 4 8 -57 8 oak_planks");
        stand(0.5, -57, -2.5, 0, 12);
        bouncePictures("garden");
    }

    /** A dark room next to a lit one with a wall of one block between them. */
    private void sealedRooms() {
        clear();
        command("time set midnight");
        command("fill -12 -61 0 12 -55 14 white_concrete");
        command("fill -11 -60 1 -1 -57 13 air");
        command("fill 1 -60 1 11 -57 13 air");
        command("setblock -2 -59 7 soul_lantern");
        command("setblock -3 -60 3 torch");
        stand(9.5, -58.4, 7.5, 90, 5);
    }

    private void sealedRoom() throws IOException {
        sealedRooms();
        // pictures of nothing would be alike whatever happens in there
        context.runOnClient(client -> client.options.gamma().set(1.0));
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        byte[] before = still("sealed-off");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        int difference = largestDifference(before, still("sealed-on"));
        // the light is multiplied in another place, which can be rounded the other way
        check("no bounced light gets through a wall", difference <= 1, difference);
        set(VanillaLightMode.SMOOTH, GlobalIllumination.ON);
        still("sealed-on-smooth");
        stand(-9.5, -58.4, 7.5, -90, 5);
        still("sealed-lit-side");
        context.runOnClient(client -> client.options.gamma().set(0.5));
    }

    /** Light follows what is built and broken. */
    private void changes() throws IOException {
        corridor();
        set(VanillaLightMode.SMOOTH, GlobalIllumination.ON);
        byte[] before = still("change-1-before");
        command("fill 3 -60 13 3 -57 18 stone");
        byte[] closed = still("change-2-closed");
        check("a wall keeps the light out", !Arrays.equals(before, closed), "pictures are the same");
        command("fill 3 -60 13 3 -57 18 air");
        check("and lets it in again when it is gone", Arrays.equals(before, still("change-3-open")), "pictures differ");
        command("setblock 7 -59 15 torch");
        still("change-4-other-lamp");
        command("setblock 7 -59 15 air");
        still("change-5-no-lamp");
        command("setblock 7 -59 15 soul_lantern");
        check("a lamp that is put back shines like before", Arrays.equals(before, still("change-6-lamp")), "pictures differ");

        // the same place looks the same no matter where the camera has been
        stand(150, -50, 90, 0, 20);
        settle();
        stand(0.5, -58.4, 2, -8, 8);
        int difference = largestDifference(before, still("change-7-back"));
        check("coming back changes nothing", difference <= 1, difference);

        int[] time = new int[1];
        command("fill 3 -60 13 3 -57 18 stone");

        while (time[0] < 100 && (time[0] < 2 || !isSettled())) {
            context.waitTicks(1);
            time[0]++;
        }

        checks.put("ticks until a change shows", time[0]);
    }

    private void entities() {
        torchRoom();
        command("summon pig -2 -60 9 {NoAI:1b,Rotation:[160f,0f]}");
        command("summon iron_golem 2.5 -60 11 {NoAI:1b,Rotation:[200f,0f]}");
        command("summon armor_stand -5 -60 8 {NoGravity:1b}");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        still("entities-vanilla");
        set(VanillaLightMode.SMOOTH, GlobalIllumination.OFF);
        still("entities-smooth");
        set(VanillaLightMode.SMOOTH, GlobalIllumination.ON);
        still("entities-smooth-bounce");
    }

    /** Sodium draws translucent terrain with other pipelines, and with others again for improved transparency. */
    private void glassAndWater() {
        clear();
        command("time set midnight");
        command("fill -8 -61 2 8 -63 14 smooth_stone");
        command("fill -7 -61 3 7 -62 13 water");
        command("fill -8 -60 14 8 -56 14 white_concrete");
        command("fill -5 -60 8 -2 -58 8 red_stained_glass");
        command("setblock 0 -57 9 lantern[hanging=true]");
        command("setblock 0 -56 9 stone");
        command("fill 4 -61 6 4 -60 6 stone");
        command("setblock 4 -59 6 torch");
        stand(0.5, -56, -1.5, 0, 30);

        for (boolean improved : new boolean[] {false, true}) {
            context.runOnClient(client -> client.options.improvedTransparency().set(improved));
            context.waitTicks(20);
            String suffix = improved ? "-improved" : "";
            set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
            still("water-off" + suffix);
            set(VanillaLightMode.SMOOTH, GlobalIllumination.ON);
            still("water-both" + suffix);
        }

        context.runOnClient(client -> client.options.improvedTransparency().set(false));
    }

    /** Off, On and Ray Traced side by side, and what only concerns the last one. */
    private void traced() throws IOException {
        boolean isAvailable = context.computeOnClient(client -> RayTracing.isAvailable());
        checks.put("ray tracing available", isAvailable);
        checks.put("reason", "" + context.<String, RuntimeException>computeOnClient(client -> RayTracing.unavailableReason()));

        corridor();
        triple("corner");

        if (!isAvailable) {
            description();
            return;
        }

        check("shadows don't use rays unless they are asked to", !VibrancySettings.hardwareRayTracing && !RayTracing.isActive(), RayTracing.describe());
        steady();
        sunlitRoom();
        triple("doorway");
        cave();
        triple("cave");
        torchRoom();
        triple("room");
        colouredWalls();
        triple("coloured-wall");
        colouredEntities();
        ledges();
        triple("ledges");
        sealedPair();
        tracedChanges();
        failure();
        description();
    }

    private void colouredEntities() {
        colouredWalls();
        command("summon iron_golem -2.6 -60 8.5 {NoAI:1b,Rotation:[180f,0f]}");
        command("summon sheep -3.5 -60 5.5 {NoAI:1b,Rotation:[180f,0f]}");
        stand(-4.6, -58.4, 2, -22, 14);
        triple("entity");
    }

    private void triple(String name) {
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        byte[] before = still(name + "-off");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        still(name + "-on");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        still(name + "-traced");
        checks.put("state, " + name, context.computeOnClient(client -> RayTracing.describe()));
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        check("nothing is left of global illumination, " + name, Arrays.equals(before, still(name + "-off-again")), "pictures differ");
    }

    /** A white room whose left wall is red and whose right wall is blue. */
    private void colouredWalls() {
        clear();
        command("time set midnight");
        command("fill -6 -61 0 6 -54 14 white_concrete");
        command("fill -5 -60 1 5 -56 13 air");
        command("fill -5 -60 1 -5 -56 13 red_concrete");
        command("fill 5 -60 1 5 -56 13 blue_concrete");
        command("setblock -3 -60 10 lantern");
        command("setblock 3 -60 10 lantern");
        stand(0.5, -57.6, 1.6, 0, 10);
    }

    /** Shapes smaller than a block, which the volume knows nothing about. */
    private void ledges() {
        clear();
        command("time set 3500");
        command("fill -8 -61 4 8 -61 16 white_concrete");
        command("fill -6 -60 12 6 -55 12 white_concrete");
        command("fill -6 -56 11 6 -56 11 smooth_quartz_slab[type=top]");
        command("fill -5 -60 11 -3 -60 11 quartz_stairs[facing=south]");
        command("fill 1 -60 9 1 -58 9 orange_concrete");
        command("fill 4 -60 8 6 -60 10 lime_concrete");
        command("fill 4 -59 9 6 -59 9 smooth_quartz_slab");
        command("fill -2 -60 7 -2 -58 7 blue_concrete");
        stand(0.5, -57, 2, 0, 14);
    }

    private void sealedPair() throws IOException {
        sealedRooms();
        context.runOnClient(client -> client.options.gamma().set(1.0));
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
        byte[] before = still("sealed-off");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        still("sealed-on");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        int difference = largestDifference(before, still("sealed-traced"));
        check("no ray gets through a wall", difference <= 1, difference);
        context.runOnClient(client -> client.options.gamma().set(0.5));
    }

    /** Nothing may crawl or flicker, neither while standing still nor after having been elsewhere. */
    private void steady() throws IOException {
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        byte[] first = still("steady-0");

        for (int i = 1; i <= 4; i++) {
            context.waitTicks(7);
            check("the light stands still, " + i, Arrays.equals(first, still("steady-" + i)), "pictures differ");
        }

        for (int step = 0; step < 6; step++) {
            stand(0.5, -58.4, 2.0 + step * 1.5, -8, 8);
        }

        stand(0.5, -58.4, 2, -8, 8);
        check("walking changes nothing", Arrays.equals(first, still("steady-walked")), "pictures differ");
        stand(200, -50, 90, 0, 20);
        settle();
        stand(0.5, -58.4, 2, -8, 8);
        int difference = largestDifference(first, still("steady-back"));
        // the surfaces were lit again with neighbours that arrived in another order, which rounds differently
        check("coming back changes nothing anybody can see", difference <= 4, difference);
    }

    private void tracedChanges() throws IOException {
        corridor();
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        byte[] before = still("traced-change-1");
        command("fill 3 -60 13 3 -57 18 stone");
        int[] ticks = new int[1];

        while (ticks[0] < 100 && (ticks[0] < 2 || !isSettled())) {
            context.waitTicks(1);
            ticks[0]++;
        }

        checks.put("ticks until a change shows, ray traced", ticks[0]);
        check("a wall keeps the light out", largestDifference(before, still("traced-change-2")) > 8, "pictures are alike");
        command("fill 3 -60 13 3 -57 18 air");
        int difference = largestDifference(before, still("traced-change-3"));
        check("and lets it in again", difference <= 2, difference);
        command("setblock 7 -59 15 torch");
        still("traced-change-4");
        command("setblock 7 -59 15 soul_lantern");
        difference = largestDifference(before, still("traced-change-5"));
        check("a lamp that is put back shines like before", difference <= 2, difference);
    }

    private void failure() {
        corridor();
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        byte[] on = still("failure-on");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        still("failure-before");
        context.runOnClient(client -> RayTracing.INSTANCE.fail(new IllegalStateException("a failure made by the test")));
        check("a failure leaves the light of On", Arrays.equals(on, still("failure-after")), "pictures differ");
        check("a failure is reported", RayTracing.getFailure() != null, "");
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
        context.waitTicks(3);
        set(VanillaLightMode.UNCHANGED, GlobalIllumination.RAY_TRACED);
        context.waitTicks(3);
        check("choosing it again gives it another try", RayTracing.getFailure() == null && RayTracing.describe().contains("surfaces="), RayTracing.describe());
    }

    /** What the settings screen says about global illumination. */
    private void description() {
        set(VanillaLightMode.SMOOTH, GlobalIllumination.RAY_TRACED);
        context.getInput().pressKey(InputConstants.KEY_F7);
        context.waitForScreen(VibrancyConfigScreen.class);
        double middle = context.computeOnClient(client -> client.getWindow().getScreenWidth() / 2.0);
        double bottom = context.computeOnClient(client -> client.getWindow().getScreenHeight() - 147.0);
        context.getInput().setCursorPos(middle, bottom);
        context.getInput().scroll(-50);
        context.waitTicks(20);
        context.takeScreenshot("settings");
        context.setScreen(() -> null);
    }

    private void terrain() {
        int[][] places = {{0, 0, 70}, {300, 0, 20}, {300, 200, -20}, {-600, 500, 75}};

        for (int i = 0; i < places.length; i++) {
            command("tick unfreeze");
            command("time set " + (i == 3 ? 2500 : 18000));
            command("tp @a %d %d %d".formatted(places[i][0], places[i][2], places[i][1]));
            context.waitTicks(60);
            game.getConnection().waitForChunksRender();
            command("execute at @a run fill ~-6 ~-3 ~-3 ~6 ~3 ~12 air");
            command("execute at @a run setblock ~ ~-3 ~7 torch");
            command("execute at @a run setblock ~5 ~-3 ~3 soul_torch");
            stand(places[i][0] + 0.5, places[i][2], places[i][1] - 2, 0, 15);
            set(VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
            still("terrain-" + i + "-off");
            long before = System.nanoTime();
            set(VanillaLightMode.SMOOTH, GlobalIllumination.ON);
            context.waitTicks(3);
            settle();
            checks.put("settled after, " + i, "%.0f ms".formatted((System.nanoTime() - before) / 1e6));
            checks.put("state, " + i, context.computeOnClient(client -> AmbientLight.INSTANCE.describe()));
            still("terrain-" + i + "-both");
        }
    }

    /** Both are off here, so nothing may look different from before they existed. */
    private void untouched() {
        torchRoom();
        still("room");
        cave();
        still("cave");
        corridor();
        still("corridor");
        sunlitRoom();
        still("sunlit-room");
    }

    /** Frame times with everything else the same, in one session. Needs an uncapped frame rate. */
    private void bench() {
        benchScene("cave", this::cave);
        benchScene("sunlit room", this::sunlitRoom);

        // the whole screen full of lit ground
        torchField();
        benchScene("torch field", () -> stand(0.5, -50, -10.5, 0, 25));
    }

    private void torchField() {
        clear();
        command("time set 3000");

        for (int x = -24; x <= 24; x += 6) {
            for (int z = 0; z <= 48; z += 6) {
                command("setblock %d -60 %d torch".formatted(x, z));
                command("setblock %d -60 %d stone_bricks".formatted(x + 2, z + 1));
            }
        }
    }

    /** What global illumination costs with nothing to do, while something changes all the time, and in fast flight. */
    private void tracedBench() {
        GlobalIllumination[] modes = GlobalIllumination.values();
        Map<String, Runnable> scenes = new LinkedHashMap<>();
        scenes.put("cave", this::cave);
        scenes.put("sunlit room", this::sunlitRoom);
        scenes.put("torch field", () -> {
            torchField();
            stand(0.5, -50, -10.5, 0, 25);
        });

        scenes.forEach((name, scene) -> {
            scene.run();

            for (int round = 0; round < 3; round++) {
                for (GlobalIllumination mode : modes) {
                    set(VanillaLightMode.UNCHANGED, mode);
                    context.waitTicks(10);
                    long before = System.nanoTime();
                    settle();
                    checks.put("settled after, %s, %s %d".formatted(name, mode, round), "%.0f ms".formatted((System.nanoTime() - before) / 1e6));
                    cost(name + ", " + mode + " " + round, () -> context.waitTicks(80));
                    checks.put("state, " + name + ", " + mode, context.computeOnClient(client -> RayTracing.describe()));
                }
            }
        });

        for (int round = 0; round < 3; round++) {
            for (GlobalIllumination mode : modes) {
                corridor();
                set(VanillaLightMode.UNCHANGED, mode);
                settle();
                cost("a lamp that changes 5 times a second, " + mode + " " + round, () -> {
                    for (int i = 0; i < 20; i++) {
                        command("setblock 7 -59 15 " + (i % 2 == 0 ? "torch" : "soul_lantern"));
                        context.waitTicks(4);
                    }
                });
                stand(0.5, -40, 100, 0, 30);
                settle();
                cost("flying 20 blocks a second, " + mode + " " + round, () -> {
                    for (int i = 0; i < 80; i++) {
                        command("tp @a 0.5 -40 %d 0 30".formatted(100 + i));
                        context.waitTicks(1);
                    }
                });
            }
        }
    }

    private void tracedTerrain() {
        // the player starts on land
        int[] start = context.computeOnClient(client -> new int[]{client.player.getBlockX(), client.player.getBlockY(), client.player.getBlockZ()});
        int[][] places = {{start[0], start[2], start[1] + 8}, {300, 0, 20}};

        for (int i = 0; i < places.length; i++) {
            int x = places[i][0];
            int z = places[i][1];
            int y = places[i][2];
            command("time set 2500");
            command("tp @a %d %d %d".formatted(x, y, z));
            context.waitTicks(60);
            game.getConnection().waitForChunksRender();

            if (i == 1) {
                command("fill %d %d %d %d %d %d air".formatted(x - 6, y - 3, z - 3, x + 6, y + 3, z + 12));
                command("setblock %d %d %d torch".formatted(x, y - 3, z + 7));
            }

            stand(x + 0.5, y, z - 2, 0, i == 0 ? 25 : 15);

            for (GlobalIllumination mode : GlobalIllumination.values()) {
                set(VanillaLightMode.UNCHANGED, mode);
                context.waitTicks(3);
                long before = System.nanoTime();
                settle();
                checks.put("settled after, terrain %d, %s".formatted(i, mode), "%.0f ms".formatted((System.nanoTime() - before) / 1e6));
                still("terrain-" + i + "-" + (mode == GlobalIllumination.RAY_TRACED ? "traced" : mode.name().toLowerCase(java.util.Locale.ROOT)));
                cost("terrain " + i + ", " + mode + " 0", () -> context.waitTicks(60));

                if (i == 0) {
                    command("tick unfreeze");
                    command("gamerule advance_time true");
                    cost("30 seconds of daylight, " + mode + " 0", () -> context.waitTicks(600));
                    checks.put("after daylight, " + mode, context.computeOnClient(client -> client.level.getGameTime() + " " + SkyLight.INSTANCE.getLightDirection() + " " + RayTracing.describe()));
                    command("gamerule advance_time false");
                    command("tick freeze");
                    command("time set 2500");
                    settle();
                }

                checks.put("state, terrain " + i + ", " + mode, context.computeOnClient(client -> RayTracing.describe()));
            }
        }

        for (GlobalIllumination mode : GlobalIllumination.values()) {
            command("tp @a %d %d %d 0 25".formatted(start[0], start[1] + 25, start[2]));
            context.waitTicks(40);
            set(VanillaLightMode.UNCHANGED, mode);
            settle();
            cost("flying over terrain, " + mode + " 0", () -> {
                for (int i = 0; i < 160; i++) {
                    command("tp @a %d %d %s 0 25".formatted(start[0], start[1] + 25, start[2] + i * 0.5));
                    context.waitTicks(1);
                }
            });
            checks.put("state, after flying, " + mode, context.computeOnClient(client -> RayTracing.describe()));
        }
    }

    private void cost(String name, Runnable work) {
        context.runOnClient(client -> {
            GpuTimer.start();
            frameTimes.clear();
        });
        work.run();
        context.runOnClient(client -> {
            double pass = GpuTimer.stop();
            long[] sorted = frameTimes.stream().skip(1).mapToLong(Long::longValue).sorted().toArray();
            checks.put("cost, " + name, "graphics card %.3f ms, of which main pass %.3f ms, frame %.3f ms, 99th percentile %.3f ms".formatted(
                    GpuTimer.withPreparation(), pass, Arrays.stream(sorted).average().orElse(0) / 1e6, sorted[sorted.length * 99 / 100] / 1e6));
        });
    }

    private void benchScene(String name, Runnable scene) {
        scene.run();

        for (int round = 0; round < 3; round++) {
            measure(name + ", off " + round, VanillaLightMode.UNCHANGED, GlobalIllumination.OFF);
            measure(name + ", smooth " + round, VanillaLightMode.SMOOTH, GlobalIllumination.OFF);
            measure(name + ", global illumination " + round, VanillaLightMode.UNCHANGED, GlobalIllumination.ON);
            measure(name + ", both " + round, VanillaLightMode.SMOOTH, GlobalIllumination.ON);
        }
    }

    private void measure(String name, VanillaLightMode vanillaLight, GlobalIllumination illumination) {
        set(vanillaLight, illumination);
        context.waitTicks(10);
        long before = System.nanoTime();
        settle();
        checks.put("settled after, " + name, "%.0f ms".formatted((System.nanoTime() - before) / 1e6));
        checks.put("state, " + name, context.computeOnClient(client -> AmbientLight.INSTANCE.describe()));
        long[] start = context.computeOnClient(client -> new long[] {System.nanoTime(), frames});
        context.waitTicks(80);
        long[] end = context.computeOnClient(client -> new long[] {System.nanoTime(), frames});
        checks.put("frame time, " + name, "%.3f ms (%d frames)".formatted((end[0] - start[0]) / 1e6 / (end[1] - start[1]), end[1] - start[1]));
    }

    // helpers

    private void lights(boolean enabled) {
        context.runOnClient(client -> {
            VibrancySettings.raytracedLightsEnabled = enabled;
            VibrancySettings.subtleLightsEnabled = enabled;
            VibrancySettings.skyLightEnabled = enabled;
        });
    }

    private void set(VanillaLightMode vanillaLight, GlobalIllumination illumination) {
        context.runOnClient(client -> {
            VibrancySettings.vanillaLight = vanillaLight;
            VibrancySettings.globalIllumination = illumination;
        });
    }

    private void clear() {
        command("tick unfreeze");
        command("kill @e[type=!player]");
        context.waitTicks(25);
        command("kill @e[type=!player]");
        command("fill -30 -60 -12 30 -53 50 air");
        command("fill -30 -52 -12 30 -48 50 air");
        command("fill -30 -61 -12 30 -61 50 grass_block");
        context.waitTicks(5);
    }

    private void command(String command) {
        game.getServer().runCommand(command);
    }

    private void stand(double x, double y, double z, float yaw, float pitch) {
        command("tp @a %s %s %s %s %s".formatted(x, y, z, yaw, pitch));
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
        // flames never look the same twice
        command("tick freeze");
        context.waitTicks(5);
        context.runOnClient(client -> client.particleEngine.clearParticles());
    }

    private boolean isSettled() {
        boolean isUsed = VibrancySettings.vanillaLight == VanillaLightMode.SMOOTH || isBouncing();
        return !isUsed || context.computeOnClient(client -> AmbientLight.INSTANCE.isSettled() && (!isTracing() || RayTracing.isSettled()));
    }

    /** Older jars have neither. */
    private static boolean isTracing() {
        return isBouncing() && VibrancySettings.globalIllumination == GlobalIllumination.RAY_TRACED && RayTracing.isAvailable() && RayTracing.getFailure() == null;
    }

    /** Older jars don't have the setting. */
    private static boolean isBouncing() {
        try {
            return !VibrancySettings.class.getField("globalIllumination").get(null).toString().equals("OFF");
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private void settle() {
        for (int ticks = 0; ticks < 1200 && !isSettled(); ticks++) {
            context.waitTicks(1);
        }

        check("the light is ready in time", isSettled(), "not after 1200 ticks: " + describe());
    }

    private String describe() {
        return context.computeOnClient(client -> AmbientLight.INSTANCE.describe() + ", " + RayTracing.describe());
    }

    private byte[] still(String name) {
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
        settle();
        context.waitTicks(20);
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(true));

        try {
            return Files.readAllBytes(context.takeScreenshot(name));
        } catch (IOException problem) {
            throw new java.io.UncheckedIOException(problem);
        }
    }

    private static int largestDifference(byte[] first, byte[] second) throws IOException {
        var a = ImageIO.read(new ByteArrayInputStream(first));
        var b = ImageIO.read(new ByteArrayInputStream(second));
        int largest = 0;

        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                for (int shift = 0; shift < 24; shift += 8) {
                    largest = Math.max(largest, Math.abs((a.getRGB(x, y) >> shift & 255) - (b.getRGB(x, y) >> shift & 255)));
                }
            }
        }

        return largest;
    }

    private void check(String name, boolean passed, Object detail) {
        checks.put(name, passed ? "ok" : "FAILED: " + detail);

        if (!passed) {
            failures.add(name + ": " + detail);
        }
    }

    private void write() {
        Map<String, Object> result = Map.of("passed", failures.isEmpty(), "failures", failures, "checks", checks);

        try {
            Files.writeString(Path.of("qa-result.json"), new GsonBuilder().setPrettyPrinting().create().toJson(result));
        } catch (IOException problem) {
            throw new java.io.UncheckedIOException(problem);
        }
    }
}
