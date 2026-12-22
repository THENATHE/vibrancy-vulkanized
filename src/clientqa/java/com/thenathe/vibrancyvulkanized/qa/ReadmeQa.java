package com.thenathe.vibrancyvulkanized.qa;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.renderer.GameRenderer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The pictures of the README, each scene once with the mod switched off and once with what it is meant to show. Scenario:
 * readme, with --size 1920x1080 and --setting 'globalIllumination.mode="ray_traced"'. --prop scenes=hall,wall takes only
 * some of them. qa/readme_images.py makes the sheets.
 */
public final class ReadmeQa implements FabricClientGameTest {
    private static boolean isRunning;

    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestSingleplayerContext game;

    static {
        // the game's block light flickers at random, pairs would not match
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

        if (!System.getProperty("vibrancy.qa.scenario", "all").equals("readme")) {
            return;
        }

        isRunning = true;
        String[] size = System.getProperty("vibrancy.qa.size", "854x480").split("x");
        Map<String, Runnable> scenes = new LinkedHashMap<>();
        scenes.put("courtyard", this::courtyard);
        scenes.put("vault", this::vault);
        scenes.put("hallway", this::hallway);
        scenes.put("daylight-room", this::daylightRoom);
        scenes.put("brick-hall", this::brickHall);
        scenes.put("walls", this::walls);
        List<String> chosen = List.of(System.getProperty("vibrancy.qa.scenes", String.join(",", scenes.keySet())).split(","));

        try {
            context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            checks.put("device", context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().toString()));
            check("ray tracing is available", context.computeOnClient(client -> RayTracing.isAvailable()), "" + context.<String, RuntimeException>computeOnClient(client -> RayTracing.unavailableReason()));
            game = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(settings -> settings.setSeed("26")).create();
            game.getConnection().waitForChunksRender();

            for (String command : new String[] {"gamerule advance_time false", "gamerule advance_weather false", "gamerule spawn_mobs false",
                    "gamerule random_tick_speed 0", "gamerule send_command_feedback false", "gamemode spectator @a"}) {
                command(command);
            }

            context.runOnClient(client -> {
                client.options.vignette().set(false);
                VibrancySettings.flickerStrength = 0;
            });

            for (String name : chosen) {
                context.runOnClient(client -> {
                    VibrancySettings.globalIllumination = GlobalIllumination.OFF;
                    VibrancySettings.fauxPbrEnabled = false;
                    VibrancySettings.rakingLightEnabled = false;
                });
                scenes.get(name).run();
                pair(name);
            }

            game.close();
        } catch (Throwable problem) {
            problem.printStackTrace();
            check("finished without an exception", false, problem);
        }

        write();
    }

    /** Two fires of different colours, whose shadows cross on the wall. Each shadow has the colour of the other fire. */
    private void courtyard() {
        clear();
        command("time set midnight");
        command("fill -14 -61 -6 14 -61 9 smooth_stone");
        command("fill -14 -60 9 14 -50 9 white_concrete");
        command("setblock -3 -60 4 campfire");
        command("setblock 3 -60 4 soul_campfire");
        command("summon iron_golem -1.9 -60 6.4 {NoAI:1b,Rotation:[180f,0f]}");
        command("summon villager 0.5 -60 6 {NoAI:1b,Rotation:[180f,0f]}");
        command("summon cow 3.2 -60 6.4 {NoAI:1b,Rotation:[100f,0f]}");
        command("fill 5 -60 7 8 -59 7 oak_fence");
        command("fill -8 -60 7 -5 -59 7 iron_bars");
        stand(0.5, -57.2, -0.2, 0, 8);
    }

    /** A soul campfire in a dark vault, with bars, a fence, stained glass and skeletons between it and the walls. */
    private void vault() {
        clear();
        command("time set midnight");
        command("fill -6 -61 -4 6 -53 10 white_concrete");
        command("fill -5 -60 -3 5 -54 9 air");
        command("fill -5 -61 -3 5 -61 9 smooth_stone");
        command("setblock 0 -60 4 soul_campfire");
        command("fill -4 -60 6 -2 -58 6 oak_fence");
        command("fill 0 -60 7 1 -59 7 yellow_stained_glass");
        command("fill 3 -60 5 3 -58 7 iron_bars");
        command("summon skeleton 2.4 -60 2.8 {NoAI:1b,Rotation:[60f,0f]}");
        command("summon skeleton -0.7 -60 6.4 {NoAI:1b,Rotation:[180f,0f]}");
        stand(-3.8, -57, -2.4, -36, 5);
    }

    /** A corridor that turns, with the lamps in the part that can't be seen from its end. */
    private void hallway() {
        clear();
        command("time set midnight");
        command("fill -8 -61 0 16 -55 20 white_concrete");
        command("fill -2 -60 1 2 -57 18 air");
        command("fill 3 -60 13 14 -57 18 air");
        command("fill 6 -60 13 14 -57 13 orange_concrete");
        command("setblock 7 -59 15 soul_lantern");
        stand(0.5, -57.6, 5, -10, 6);
        illuminate();
    }

    private void daylightRoom() {
        clear();
        command("time set 2500");
        command("fill -8 -61 0 8 -54 18 white_concrete");
        command("fill -7 -61 1 7 -61 17 oak_planks");
        command("fill -7 -60 1 7 -56 17 air");
        command("fill 7 -60 13 7 -56 17 red_concrete");
        command("fill -7 -60 13 -7 -56 17 lime_concrete");
        command("fill 8 -60 6 8 -57 12 air");
        stand(-3, -56.4, 1.6, -30, 8);
        illuminate();
    }

    private void brickHall() {
        clear();
        command("time set midnight");
        command("fill -8 -61 -4 8 -54 24 deepslate_bricks");
        command("fill -7 -60 -3 7 -55 23 air");
        command("fill -2 -61 -3 2 -61 23 polished_andesite");

        for (int z = 3; z <= 19; z += 8) {
            command("fill -5 -60 %d -5 -55 %d stone_bricks".formatted(z, z));
            command("fill 5 -60 %d 5 -55 %d stone_bricks".formatted(z, z));
            command("setblock -4 -58 %d wall_torch[facing=east]".formatted(z));
            command("setblock 4 -58 %d wall_torch[facing=west]".formatted(z));
        }

        stand(0.5, -58.4, -1.5, 0, 6);
        context.runOnClient(client -> {
            VibrancySettings.fauxPbrEnabled = true;
            VibrancySettings.rakingLightEnabled = true;
        });
    }

    private void walls() {
        clear();
        command("time set midnight");
        command("fill -29 -61 0 9 -61 12 stone");
        command("fill -29 -60 8 -2 -49 8 cobblestone");
        command("fill -1 -60 8 1 -49 8 bricks");
        command("fill 2 -60 8 9 -49 8 stone_bricks");
        command("setblock -2 -58 7 wall_torch[facing=north]");
        command("setblock 2 -58 7 wall_torch[facing=north]");
        stand(3.4, -57.8, 5.2, 30, 3);
        context.runOnClient(client -> VibrancySettings.rakingLightEnabled = true);
    }

    private void illuminate() {
        context.runOnClient(client -> VibrancySettings.globalIllumination = GlobalIllumination.RAY_TRACED);
    }

    private void pair(String name) {
        context.runOnClient(client -> VibrancySettings.enabled = false);
        byte[] before = still(name + "-before");
        context.runOnClient(client -> VibrancySettings.enabled = true);
        check("the mod shows, " + name, !Arrays.equals(before, still(name + "-after")), "pictures are the same");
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

    /** The position is that of the eyes. */
    private void stand(double x, double y, double z, float yaw, float pitch) {
        command("tp @a %s %s %s %s %s".formatted(x, y - 1.62, z, yaw, pitch));
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
        // what broke while the scene was built
        command("kill @e[type=item]");
        context.waitTicks(5);
        // flames never look the same twice
        command("tick freeze");
        context.waitTicks(5);
        context.runOnClient(client -> client.particleEngine.clearParticles());
    }

    private boolean isSettled() {
        return context.computeOnClient(client -> !VibrancySettings.enabled || VibrancySettings.globalIllumination == GlobalIllumination.OFF
                || AmbientLight.INSTANCE.isSettled() && RayTracing.isSettled());
    }

    private byte[] still(String name) {
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();

        for (int ticks = 0; ticks < 1200 && !isSettled(); ticks++) {
            context.waitTicks(1);
        }

        check("the light is ready, " + name, isSettled(), "not after 1200 ticks");
        context.waitTicks(40);
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(true));

        try {
            return Files.readAllBytes(context.takeScreenshot(name));
        } catch (IOException problem) {
            throw new java.io.UncheckedIOException(problem);
        }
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
