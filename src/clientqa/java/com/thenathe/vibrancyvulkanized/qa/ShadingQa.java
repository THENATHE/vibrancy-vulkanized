package com.thenathe.vibrancyvulkanized.qa;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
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
 * Faux PBR and raking light. Scenarios: shading (scenes with each of them off and on), shading-terrain (generated terrain),
 * shading-bench (graphics and frame times).
 */
public final class ShadingQa implements FabricClientGameTest {
    private static long frames;
    private static boolean isRunning;

    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestSingleplayerContext game;

    static {
        LevelRenderEvents.AFTER_RENDER_PASS.register(c -> frames++);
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

        if (!scenario.startsWith("shading")) {
            return;
        }

        isRunning = true;
        String[] size = System.getProperty("vibrancy.qa.size", "854x480").split("x");

        try {
            context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            checks.put("device", context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().toString()));
            game = context.worldBuilder().setUseConsistentSettings(!scenario.equals("shading-terrain")).adjustSettings(settings -> settings.setSeed("26")).create();
            game.getConnection().waitForChunksRender();
            command("gamerule advance_time false");
            command("gamerule advance_weather false");
            command("gamerule spawn_mobs false");
            command("gamerule random_tick_speed 0");
            command("gamerule send_command_feedback false");
            command("gamemode spectator @a");
            context.runOnClient(client -> client.options.vignette().set(false));

            switch (scenario) {
                case "shading-bench" -> bench();
                case "shading-terrain" -> terrain();
                default -> {
                    shine();
                    raking();
                    together();
                }
            }

            game.close();
        } catch (Throwable problem) {
            problem.printStackTrace();
            check("finished without an exception", false, problem);
        }

        write();
    }

    private void shine() {
        torchFloor();
        pictures("shine-floor", true, false);

        lake();
        pictures("shine-water", true, false);

        // the same with improved transparency, where translucent light is drawn at another time
        context.runOnClient(client -> client.options.improvedTransparency().set(true));
        context.waitTicks(20);
        pictures("shine-water-improved", true, false);
        context.runOnClient(client -> client.options.improvedTransparency().set(false));
        context.waitTicks(20);

        materials();
        pictures("shine-materials", true, false);
        stand(0.5, -52, 9.5, 0, 88);
        pictures("shine-materials-above", true, false);

        sunset();
        pictures("shine-low-sun", true, false);
        // without light from the sky there is still a sky
        context.runOnClient(client -> VibrancySettings.skyLightEnabled = false);
        pictures("shine-no-sky-light", true, false);
        context.runOnClient(client -> VibrancySettings.skyLightEnabled = true);
    }

    private void raking() {
        wall();
        pictures("raking-wall", false, true);
        planks();
        pictures("raking-planks", false, true);
        lake();
        pictures("raking-water", false, true);
        rocks();
        pictures("raking-sunrise", false, true);
    }

    private void together() {
        hall();
        pictures("both-hall", true, true);
    }

    private void torchFloor() {
        clear();
        command("time set midnight");
        command("fill -12 -61 -4 -4 -61 30 stone");
        command("fill -3 -61 -4 3 -61 30 deepslate_tiles");
        command("fill 4 -61 -4 12 -61 30 polished_deepslate");
        command("fill -12 -60 16 12 -56 16 stone_bricks");
        command("setblock 0 -60 10 torch");
        command("setblock -8 -60 11 soul_torch");
        command("setblock 8 -60 11 torch");
        stand(0.5, -58.4, 0.5, 0, 14);
    }

    private void lake() {
        clear();
        command("time set 4000");
        command("fill -20 -62 -6 20 -63 28 sand");
        command("fill -20 -61 -6 20 -61 28 water");
        command("fill -20 -61 29 20 -60 34 grass_block");
        command("fill -8 -59 30 -8 -56 30 oak_log");
        command("fill -10 -56 28 -6 -54 32 oak_leaves[persistent=true]");
        command("fill 4 -59 30 9 -56 33 stone_bricks");
        stand(0.5, -58.8, -4.5, 0, 9);
    }

    private void materials() {
        clear();
        command("time set midnight");
        String[] blocks = {"white_wool", "dirt", "oak_planks", "stone", "polished_andesite", "iron_block", "gold_block", "blue_ice"};

        for (int i = 0; i < blocks.length; i++) {
            command("fill %d -61 0 %d -61 24 %s".formatted(i * 2 - 8, i * 2 - 7, blocks[i]));
        }

        command("fill -8 -60 15 7 -56 15 deepslate_bricks");
        command("setblock -4 -59 12 lantern");
        command("setblock 3 -59 12 lantern");
        command("setblock -4 -60 12 oak_fence");
        command("setblock 3 -60 12 oak_fence");
        stand(0, -58.4, 2.5, 0, 16);
    }

    private void sunset() {
        clear();
        command("time set 12200");
        command("fill -30 -61 -12 30 -61 50 stone");
        command("fill -30 -61 4 -10 -61 12 water");
        command("fill -30 -61 16 -4 -61 24 grass_block");
        command("fill -12 -60 13 -12 -57 13 stone_bricks");
        command("fill -18 -60 2 -18 -58 2 oak_log");
        command("fill -6 -61 -12 4 -61 4 smooth_stone");
        stand(2.5, -58.4, 8.5, 90, 6);
    }

    private void wall() {
        clear();
        command("time set midnight");
        command("fill -9 -61 0 9 -61 12 stone");
        command("fill -9 -60 8 -4 -55 8 cobblestone");
        command("fill -3 -60 8 2 -55 8 bricks");
        command("fill 3 -60 8 9 -55 8 stone_bricks");
        command("setblock -4 -58 7 wall_torch[facing=north]");
        command("setblock 3 -58 7 wall_torch[facing=north]");
        stand(0.5, -58, 4.2, 0, 0);
    }

    private void planks() {
        clear();
        command("time set midnight");
        command("fill -9 -61 -2 -1 -61 14 oak_planks");
        command("fill 0 -61 -2 9 -61 14 spruce_planks");
        command("fill -9 -60 13 9 -57 13 oak_log");
        command("setblock -4 -60 8 torch");
        command("setblock 5 -60 7 torch");
        stand(0.5, -58.2, 4.5, 0, 28);
    }

    private void rocks() {
        clear();
        command("time set 700");
        command("fill -30 -61 -12 30 -61 50 stone");
        int[][] rocks = {{-7, 8, 3, 3}, {-3, 14, 5, 4}, {6, 10, 3, 2}, {10, 18, 5, 5}, {-14, 18, 6, 5}, {2, 24, 7, 6}};

        for (int[] rock : rocks) {
            for (int y = 0; y < rock[3]; y++) {
                int width = Math.max(rock[2] - y, 1);
                command("fill %d %d %d %d %d %d %s".formatted(rock[0] - width, -60 + y, rock[1] - width, rock[0] + width / 2, -60 + y, rock[1] + width, y % 3 == 2 ? "andesite" : y % 2 == 0 ? "stone" : "cobblestone"));
            }
        }

        stand(1.5, -57.2, 1.5, 30, 14);
    }

    private void hall() {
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
    }

    /** With both off before and after, which has to look the same. */
    private void pictures(String name, boolean shine, boolean raking) {
        set(false, false);
        byte[] before = still(name + "-off");
        set(shine, raking);
        byte[] on = still(name + "-on");
        check("it shows, " + name, !Arrays.equals(before, on), "pictures are the same");
        set(false, false);
        check("nothing is left of it, " + name, name.contains("water") || Arrays.equals(before, still(name + "-off-again")), "pictures differ");
    }

    private void terrain() {
        int[][] places = {{0, 0, 800}, {300, 0, 4000}, {-600, 500, 12300}, {900, -400, 6000}};

        for (int i = 0; i < places.length; i++) {
            command("tick unfreeze");
            command("time set " + places[i][2]);
            command("execute positioned %d 0 %d run spreadplayers ~ ~ 0 1 false @a".formatted(places[i][0], places[i][1]));
            context.waitTicks(60);
            game.getConnection().waitForChunksRender();
            command("execute as @a at @s run tp @s ~ ~3 ~ %d 14".formatted(i == 2 ? 90 : -90));
            context.waitTicks(20);
            game.getConnection().waitForChunksRender();
            command("tick freeze");
            set(false, false);
            still("terrain-" + i + "-off");
            set(true, false);
            still("terrain-" + i + "-shine");
            set(false, true);
            still("terrain-" + i + "-raking");
            set(true, true);
            still("terrain-" + i + "-both");
        }
    }

    private void bench() {
        torchFloor();

        for (int x = -10; x <= 10; x += 4) {
            for (int z = 2; z <= 14; z += 4) {
                command("setblock %d -60 %d torch".formatted(x, z));
            }
        }

        benchScene("torches");
        lake();
        benchScene("lake");
        rocks();
        benchScene("rocks");
    }

    private void benchScene(String name) {
        context.waitTicks(40);

        for (int round = 0; round < 3; round++) {
            measure(name + ", off " + round, false, false);
            measure(name + ", faux pbr " + round, true, false);
            measure(name + ", raking light " + round, false, true);
            measure(name + ", both " + round, true, true);
        }
    }

    private void measure(String name, boolean shine, boolean raking) {
        set(shine, raking);
        context.waitTicks(20);
        long[] start = context.computeOnClient(client -> {
            GpuTimer.start();
            return new long[] {System.nanoTime(), frames};
        });
        context.waitTicks(80);
        double graphics = context.computeOnClient(client -> GpuTimer.stop());
        long[] end = context.computeOnClient(client -> new long[] {System.nanoTime(), frames});
        checks.put(name, "graphics %.3f ms, frame %.3f ms".formatted(graphics, (end[0] - start[0]) / 1e6 / (end[1] - start[1])));
    }

    // helpers

    private void set(boolean shine, boolean raking) {
        context.runOnClient(client -> {
            VibrancySettings.fauxPbrEnabled = shine;
            VibrancySettings.rakingLightEnabled = raking;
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
        command("fill -30 -62 -12 30 -63 50 dirt");
        context.waitTicks(5);
    }

    private void command(String command) {
        game.getServer().runCommand(command);
    }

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

    private byte[] still(String name) {
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
        context.waitTicks(20);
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
