package com.thenathe.vibrancyvulkanized.qa;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Compares ray traced shadows with shadow maps in the same scenes. Scenarios: rt (all of them), rt-unavailable (for
 * OpenGL and devices without support), rt-restart (started with the setting off), rt-bench (frame times of both, where
 * --prop rounds=N and --prop budget=NAME make it shorter),
 * rt-terrain (generated terrain), rt-budget (limits for ray traced lights), rt-rejected (a driver that rejects one shader, with
 * --pack qa/broken_entity_rays). All but rt-restart need --setting rayTracing.enabled=true.
 */
public final class RayTracingQa implements FabricClientGameTest {
    private static long frames;

    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestSingleplayerContext game;

    static {
        LevelRenderEvents.AFTER_RENDER_PASS.register(c -> frames++);
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        String scenario = System.getProperty("vibrancy.qa.scenario", "all");

        if (!scenario.startsWith("rt")) {
            return;
        }

        String[] size = System.getProperty("vibrancy.qa.size", "854x480").split("x");

        try {
            context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            checks.put("device", context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().toString()));
            checks.put("ray tracing available", context.computeOnClient(client -> RayTracing.isAvailable()));
            checks.put("reason", context.<String, RuntimeException>computeOnClient(client -> "" + RayTracing.unavailableReason()));
            boolean isRequested = context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().underlyingExtensions().toString()).contains("VK_KHR_ray_query");
            check("ray queries are only asked for if they are turned on at the start", isRequested == RayTracing.isAvailable(), "");
            enter(scenario);

            switch (scenario) {
                case "rt-unavailable" -> unavailable();
                case "rt-restart" -> restart();
                case "rt-rejected" -> rejected();
                case "rt-bench" -> bench();
                case "rt-terrain" -> terrain();
                case "rt-budget" -> budget();
                case "rt-plants" -> {
                    plants();
                    compare("plants");
                }
                default -> {
                    scenes();
                    budget();
                    changes();
                    toggling();
                    reload();
                    options();
                    dimensions();
                    travel();
                    edgeOfTheWorld();
                    rejoin();
                    failure();
                }
            }

            game.close();
        } catch (Throwable problem) {
            problem.printStackTrace();
            check("finished without an exception", false, problem);
        }

        write();
    }

    private void enter(String scenario) {
        game = context.worldBuilder()
                .setUseConsistentSettings(!scenario.equals("rt-terrain"))
                .adjustSettings(settings -> settings.setSeed("26"))
                .create();
        game.getConnection().waitForChunksRender();

        for (String command : new String[] {"gamerule advance_time false", "gamerule advance_weather false", "gamerule spawn_mobs false",
                "gamerule random_tick_speed 0", "gamemode spectator @a", "gamerule send_command_feedback false", "kill @e[type=!player]", "time set midnight"}) {
            command(command);
        }
    }

    private void scenes() {
        shapes();
        compare("shapes");
        check("lights are ray traced", allRayTraced(), describe());

        glass();
        compare("glass");

        water();
        compare("water");

        lake();
        compare("lake");

        surfaces();
        compare("surfaces");
        command("kill @e[type=!player]");

        tintedEntities();
        compare("tinted-entities");
        command("kill @e[type=!player]");

        entities();
        compare("entities");
        rayTracing(true);
        check("entities keep their shadow maps", EntityShadowMaps.INSTANCE.getCount() == 1, EntityShadowMaps.INSTANCE.getCount());
        command("kill @e[type=!player]");

        borders();
        compare("borders");

        plants();
        compare("plants");
    }

    /** Thin crossed quads, each moved a little by the game. */
    private void plants() {
        clear();
        command("setblock 0 -60 6 torch");
        String[] plants = {"short_grass", "fern", "poppy", "short_grass", "dandelion", "short_grass", "oxeye_daisy"};

        for (int x = -5; x <= 5; x++) {
            for (int z = 2; z <= 11; z++) {
                if ((x + z * 3) % 4 == 0 && (x != 0 || z != 6)) {
                    command("setblock %d -61 %d grass_block".formatted(x, z));
                    command("setblock %d -60 %d %s".formatted(x, z, plants[(x + 5 + z) % plants.length]));
                }
            }
        }

        stand(0.5, -56.5, 0.5, 0, 38);
    }

    /** Lights beyond the limits use shadow maps beside the others, and get there without a jump. */
    private void budget() {
        rayTracing(true);
        manyLights();
        settle();
        int visible = context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().size());
        int limit = VibrancySettings.maxRayTracedLights;
        int distance = VibrancySettings.rayTracedLightDistance;
        check("the scene has more lights than the limit", visible > limit, visible);
        check("no more than the limit are ray traced", traced() > 0 && traced() <= limit, traced());
        picture("budget-default");

        VibrancySettings.maxRayTracedLights = 400;
        VibrancySettings.rayTracedLightDistance = 256;
        settle();
        check("all are ray traced with high limits", traced() == visible, traced() + "/" + visible);
        picture("budget-all-traced");

        VibrancySettings.maxRayTracedLights = 24;
        context.waitTicks(4);
        check("lights change over time", context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream()
                .anyMatch(light -> light.getTracedShare() > 0 && light.getTracedShare() < 1)), "");
        check("none is dark meanwhile", BlockLightRenderer.INSTANCE.getRendered() == visible, BlockLightRenderer.INSTANCE.getRendered());
        picture("budget-changing");
        settle();
        check("the limit is kept", traced() > 0 && traced() <= 24, traced());
        check("all lights are drawn", BlockLightRenderer.INSTANCE.getRendered() == visible, BlockLightRenderer.INSTANCE.getRendered());
        picture("budget-24-lights");

        VibrancySettings.maxRayTracedLights = 400;
        VibrancySettings.rayTracedLightDistance = 24;
        settle();
        check("the distance is kept", traced() > 0 && context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream()
                .allMatch(light -> BlockLightRenderer.INSTANCE.isTraced(light) == (light.distanceSquared <= 24 * 24))), traced());
        picture("budget-24-blocks");
        rayTracing(false);
        picture("budget-maps");
        VibrancySettings.maxRayTracedLights = limit;
        VibrancySettings.rayTracedLightDistance = distance;
        rayTracing(true);

        context.getInput().pressKey(InputConstants.KEY_F7);
        context.waitForScreen(VibrancyConfigScreen.class);
        context.getInput().pressKey(InputConstants.KEY_TAB);

        for (int i = 0; i < 4; i++) {
            context.getInput().pressKey(InputConstants.KEY_RIGHT);
        }

        context.waitTicks(2);
        picture("config-ray-tracing");
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(2);
    }

    private long traced() {
        return context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream().filter(BlockLightRenderer.INSTANCE::isTraced).count());
    }

    private void shapes() {
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 6 torch");
        command("fill 2 -60 6 2 -59 6 oak_fence");
        command("setblock -2 -60 7 oak_stairs");
        command("setblock -1 -60 8 ladder[facing=north]");
        command("setblock 1 -60 8 stone_brick_wall");
        command("setblock -3 -60 5 oak_leaves[persistent=true]");
        command("fill 3 -60 9 5 -59 9 iron_bars");
        command("setblock 4 -60 8 soul_torch");
        command("setblock -5 -58 9 stone");
        command("setblock -5 -59 9 lantern[hanging=true]");
        stand(0.5, -57.5, -1.5, 0, 22);
    }

    private void glass() {
        clear();
        command("setblock 0 -60 6 torch");
        command("fill -3 -60 8 -2 -59 8 red_stained_glass");
        command("fill -1 -60 8 0 -59 8 lime_stained_glass");
        command("fill 1 -60 8 2 -59 8 blue_stained_glass_pane");
        command("fill -8 -60 12 8 -55 12 white_concrete");
        stand(0.5, -56, 0.5, 0, 25);
    }

    private void water() {
        clear();
        command("fill -6 -61 3 6 -61 12 sand");
        command("fill -6 -60 3 6 -58 12 white_concrete");
        command("fill -5 -60 4 5 -58 11 water");
        command("setblock 0 -56 7 stone");
        command("setblock 0 -57 7 lantern[hanging=true]");
        command("setblock 2 -60 8 stone_bricks");
        command("fill -6 -57 12 6 -53 12 white_concrete");
        stand(0.5, -53.5, 1.5, 0, 45);
    }

    /** The bed is lit through one layer of water, by a light above and one that is inside of it. */
    private void lake() {
        clear();
        command("fill -8 -61 2 8 -64 14 sandstone");
        command("fill -7 -61 3 7 -62 13 water");
        command("setblock -2 -58 7 lantern[hanging=true]");
        command("setblock -2 -57 7 stone");
        command("setblock 4 -61 8 stone");
        command("setblock 4 -62 7 sea_lantern");
        stand(0.5, -56, 1.5, 0, 50);
    }

    /** What is see-through is lit itself, from the front and from behind. */
    private void surfaces() {
        command("fill -8 -61 2 8 -64 14 dirt");
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 5 torch");
        command("fill -5 -60 8 -3 -58 8 red_stained_glass");
        command("fill -2 -60 3 -1 -59 3 light_blue_stained_glass");
        command("fill 2 -60 3 3 -59 3 yellow_stained_glass_pane");
        command("fill 1 -60 8 3 -60 10 water");
        command("fill 0 -60 7 0 -60 11 glass");
        command("fill 4 -60 7 4 -60 11 glass");
        command("fill 1 -60 7 3 -60 7 glass");
        command("fill 1 -60 11 3 -60 11 glass");
        command("summon slime 6.5 -60 8 {NoAI:1b,Size:2,Rotation:[180f,0f]}");
        stand(0.5, -57, -2.5, 0, 22);
    }

    private void tintedEntities() {
        clear();
        command("fill -8 -60 10 8 -55 10 white_concrete");
        command("setblock 0 -60 4 torch");
        command("summon slime 1.8 -60 7 {NoAI:1b,Size:2,Rotation:[180f,0f]}");
        command("summon cow -2 -60 7 {NoAI:1b,Rotation:[180f,0f]}");
        stand(0.5, -57.5, -1.5, 0, 22);
    }

    private void entities() {
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 5 torch");
        command("setblock 3 -60 7 chest");
        command("setblock -4 -60 7 stone");
        command("summon armor_stand -1.5 -60 7.5 {NoGravity:1b,ShowArms:1b,equipment:{chest:{id:\"iron_chestplate\"}}}");
        command("summon pig 1.5 -60 7.5 {NoAI:1b,Rotation:[90f,0f]}");
        // half in the shadow of the stone
        command("summon armor_stand -5.5 -60 9.0 {NoGravity:1b}");
        stand(0.5, -57.5, -1.5, 0, 22);
    }

    private void borders() {
        clear();
        command("setblock -1 -60 15 torch");
        command("setblock 1 -60 17 stone");
        command("setblock -3 -60 14 stone");
        stand(-0.5, -53, 8.5, 0, 45);
    }

    /** Block changes have to reach the structure. */
    private void changes() {
        rayTracing(true);
        shapes();
        settle();
        command("setblock 0 -59 5 stone");
        command("setblock -2 -60 7 air");
        settle();
        picture("changed-traced");
        rayTracing(false);
        picture("changed-maps");
        rayTracing(true);
        command("setblock 4 -60 8 air");
        settle();
        check("a removed light is gone", BlockLightRenderer.INSTANCE.getTotal() == 2, BlockLightRenderer.INSTANCE.getTotal());
    }

    private void toggling() {
        shapes();

        for (int i = 0; i < 20; i++) {
            boolean on = i % 2 == 0;
            context.runOnClient(client -> VibrancySettings.hardwareRayTracing = on);
            context.waitTicks(i % 5);
        }

        rayTracing(true);
        check("traces again after toggling", allRayTraced(), describe());
        picture("toggled-traced");
        // the first frames after turning it off, which must not be without light
        context.runOnClient(client -> VibrancySettings.hardwareRayTracing = false);
        context.waitTicks(1);
        picture("toggled-first-frame-of-maps");
        check("everything has a shadow map at once", context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream()
                .allMatch(light -> BlockLightRenderer.INSTANCE.getShadowMaps().isReady(light))), "");
        check("ray tracing is released", !RayTracing.isActive(), describe());
    }

    private void reload() {
        rayTracing(true);
        context.runOnClient(client -> client.reloadResourcePacks());
        context.waitTicks(100);
        game.getConnection().waitForChunksRender();
        settle();
        check("traces again after a resource reload", allRayTraced(), describe());
        picture("reloaded-traced");
    }

    private void options() {
        // the validation layer rejects a render pass of the game's own in this mode, and the game crashes on that
        if (!Boolean.getBoolean("vibrancy.qa.skipImprovedTransparency")) {
            glass();
            rayTracing(true);
            context.runOnClient(client -> client.options.improvedTransparency().set(true));
            context.waitTicks(20);
            game.getConnection().waitForChunksRender();
            compare("improved-transparency");
            context.runOnClient(client -> client.options.improvedTransparency().set(false));
        }

        shapes();
        context.runOnClient(client -> client.options.cutoutLeaves().set(false));
        context.waitTicks(20);
        game.getConnection().waitForChunksRender();
        compare("opaque-leaves");
        context.runOnClient(client -> client.options.cutoutLeaves().set(true));
        context.waitTicks(20);
    }

    private void dimensions() {
        rayTracing(true);

        for (String dimension : new String[] {"the_nether", "the_end"}) {
            command("execute in minecraft:%s run tp @a 0.5 82.5 -1.5 0 22".formatted(dimension));
            context.waitTicks(60);

            for (String command : new String[] {"fill -10 79 -4 10 90 14 air", "fill -8 79 0 8 79 14 smooth_stone", "fill -8 80 12 8 85 12 white_concrete",
                    "setblock 0 80 6 torch", "setblock 2 80 7 stone", "setblock -2 80 7 oak_leaves[persistent=true]"}) {
                command("execute in minecraft:%s run %s".formatted(dimension, command));
            }

            context.waitTicks(20);
            game.getConnection().waitForChunksRender();
            compare(dimension);
            check("lights are ray traced in " + dimension, BlockLightRenderer.INSTANCE.getTotal() > 0 && allRayTraced(), describe());
        }

        command("execute in minecraft:overworld run tp @a 0.5 -57.5 -1.5 0 22");
        context.waitTicks(60);
        game.getConnection().waitForChunksRender();
        settle();
        picture("back-in-the-overworld-traced");
        check("traces again after changing dimension", allRayTraced(), describe());
    }

    /** What is far away has to be freed. */
    private void travel() {
        for (int i = 1; i <= 4; i++) {
            int x = i * 400;
            stand(x + 0.5, -57.5, -1.5, 0, 22);
            command("fill %d -60 12 %d -55 12 white_concrete".formatted(x - 8, x + 8));
            command("setblock %d -60 6 torch".formatted(x));
            command("setblock %d -60 8 stone".formatted(x + 1));
            context.waitTicks(10);
            settle();
            check("lights are ray traced after " + x + " blocks", BlockLightRenderer.INSTANCE.getTotal() == 1 && allRayTraced(), describe());
            checks.put("memory after " + x + " blocks", describe());
        }

        picture("travelled-traced");
        // longer than sections are kept without a light
        context.waitTicks(20 * 12);
        checks.put("memory after a while", describe());
        stand(0.5, -57.5, -1.5, 0, 22);
        command("fill -30 -60 -12 30 -53 50 air");
        context.waitTicks(20 * 12);
        checks.put("memory without lights", describe());
    }

    /** Lights next to chunks that aren't loaded can't be ray traced, and have to be drawn with shadow maps beside the others. */
    private void edgeOfTheWorld() {
        for (int z = 8; z < 128; z += 8) {
            command("setblock 0 -60 %d torch".formatted(z));
        }

        settle();
        int visible = context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().size());
        long traced = context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream()
                .filter(light -> BlockLightRenderer.INSTANCE.getShadows().isReady(light)).count());
        checks.put("lights at the edge", "%d of %d ray traced".formatted(traced, visible));
        check("some lights use shadow maps beside ray tracing", traced > 0 && traced < visible, traced + "/" + visible);
        check("all of them are drawn", BlockLightRenderer.INSTANCE.getRendered() == visible, BlockLightRenderer.INSTANCE.getRendered());
        picture("edge-traced");
        rayTracing(false);
        picture("edge-maps");
    }

    private void terrain() {
        int[][] places = {{0, 0}, {300, 0}, {2000, -1500}, {0, 0}};

        for (int i = 0; i < places.length; i++) {
            int x = places[i][0];
            int z = places[i][1];
            // The height is only known where chunks are loaded.
            command("forceload add %d %d".formatted(x, z));
            context.waitTicks(60);
            command("execute positioned %d 0 %d positioned over motion_blocking run tp @a ~ ~12 ~ 30 35".formatted(x, z));
            command("forceload remove all");
            context.waitTicks(10);
            check("arrived at place " + i, context.computeOnClient(client -> Math.abs(client.player.getX() - x) < 2.0
                    && Math.abs(client.player.getZ() - z) < 2.0), "%d, %d".formatted(x, z));

            for (int torch = 0; torch < 24; torch++) {
                command("execute at @a positioned ~%d ~ ~%d positioned over motion_blocking_no_leaves run setblock ~ ~ ~ torch keep"
                        .formatted(torch % 6 * 6 - 15, torch / 6 * 8 - 4));
            }

            context.waitTicks(80);
            game.getConnection().waitForChunksRender();
            compare("terrain-" + i);
            checks.put("structure, place " + i, describe());
            check("lights are ray traced at place " + i, allRayTraced(), describe());
        }
    }

    private void rejoin() {
        rayTracing(true);
        game.close();
        check("the world is left", context.computeOnClient(client -> client.level == null), "");
        enter("rt");
        shapes();
        settle();
        check("traces again in another world", allRayTraced(), describe());
        picture("rejoined-traced");
    }

    /** Breaks the mesher on purpose. The next block change makes the update throw. */
    private void failure() {
        context.runOnClient(client -> {
            try {
                var scene = RayTracing.class.getDeclaredField("scene");
                scene.setAccessible(true);
                Object mesher = field(field(scene.get(null), "terrain"), "mesher");
                ((ExecutorService) field(mesher, "worker")).shutdown();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        command("setblock 0 -59 5 stone");
        context.waitTicks(10);
        check("a failure is reported", RayTracing.getFailure() != null, "");
        check("a failure turns ray tracing off", !RayTracing.isActive() && VibrancySettings.hardwareRayTracing, "");
        check("lights are drawn after a failure", BlockLightRenderer.INSTANCE.getRendered() > 0, BlockLightRenderer.INSTANCE.getRendered());
        picture("failed-maps");
        rayTracing(false);
        rayTracing(true);
        check("turning it off and on tries again", allRayTraced(), describe());
        picture("recovered-traced");
    }

    /** The torch's smoke differs between two pictures. */
    private void clearSmoke() {
        context.runOnClient(client -> client.particleEngine.clearParticles());
    }

    /** With the pack in qa/broken_entity_rays, whose shader with rays works for terrain but not for entities. */
    private void rejected() throws IOException {
        VibrancySettings.flickerStrength = 0;
        shapes();
        settle();
        check("terrain is ray traced", allRayTraced(), describe());
        entities();
        context.waitTicks(20);
        check("ray tracing is given up", RayTracing.getFailure() != null && !RayTracing.isActive(), RayTracing.getFailure());
        check("the light is still drawn", BlockLightRenderer.INSTANCE.getRendered() == 1, BlockLightRenderer.INSTANCE.getRendered());
        picture("rejected");
        clearSmoke();
        byte[] fallback = Files.readAllBytes(context.takeScreenshot("rejected-again"));
        rayTracing(false);
        clearSmoke();
        int difference = AmbientQa.largestDifference(fallback, Files.readAllBytes(context.takeScreenshot("shadow-maps")));
        // the game's own torch light flickers by a few levels, an entity without this light is off by far more
        check("entities are lit as with shadow maps", difference <= 8, difference);
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    /** Turning it on in a game that was started without it is saved, but changes nothing yet. */
    private void restart() {
        check("the game was started with it off", !VibrancySettings.hardwareRayTracing, "");
        check("it needs a restart", context.computeOnClient(client -> !RayTracing.isAvailable() && RayTracing.getNeedsRestart()), RayTracing.unavailableReason());
        shapes();
        picture("before");
        pressSwitch("restart-switch");
        check("the choice is kept", VibrancySettings.hardwareRayTracing && configFile().contains("\"rayTracing.enabled\": true"), configFile());
        context.waitTicks(20);
        check("shadow maps are used until then", !RayTracing.isActive() && RayTracing.getFailure() == null && BlockLightRenderer.INSTANCE.getRendered() == 3,
                BlockLightRenderer.INSTANCE.getRendered());
        picture("after");
        pressSwitch("restart-switch-off");
        check("it can be turned off again", !VibrancySettings.hardwareRayTracing, configFile());
    }

    /** Presses the switch on the last page of the config screen. */
    private void pressSwitch(String name) {
        context.getInput().pressKey(InputConstants.KEY_F7);
        context.waitForScreen(VibrancyConfigScreen.class);
        context.getInput().pressKey(InputConstants.KEY_TAB);

        for (int i = 0; i < 4; i++) {
            context.getInput().pressKey(InputConstants.KEY_RIGHT);
        }

        context.waitTicks(2);
        context.getInput().pressKey(InputConstants.KEY_DOWN);
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(2);
        picture(name);
        context.clickScreenButton("gui.done");
        context.waitTicks(2);
    }

    private static String configFile() {
        try {
            return Files.readString(Path.of("config/vibrancy_vulkanized.json"));
        } catch (IOException problem) {
            return problem.toString();
        }
    }

    /** The setting has to do nothing at all here. */
    private void unavailable() {
        check("not available", !context.computeOnClient(client -> RayTracing.isAvailable()), "");
        context.runOnClient(client -> VibrancySettings.hardwareRayTracing = false);
        shapes();
        picture("setting-off");
        context.runOnClient(client -> VibrancySettings.hardwareRayTracing = true);
        context.waitTicks(20);
        picture("setting-on");
        check("shadow maps are used", !RayTracing.isActive() && BlockLightRenderer.INSTANCE.getRendered() == 3, BlockLightRenderer.INSTANCE.getRendered());
        glass();
        picture("setting-on-glass");
    }

    /** Frame times of both, in turns. Needs an uncapped frame rate. */
    private void bench() {
        // sky light is the same for both
        VibrancySettings.skyLightEnabled = false;
        shapes();
        rounds("three lights close up");
        manyLights();
        rounds("81 lights");
    }

    private void manyLights() {
        clear();

        for (int x = -24; x <= 24; x += 6) {
            for (int z = 0; z <= 48; z += 6) {
                command("setblock %d -60 %d torch".formatted(x, z));
                command("setblock %d -60 %d %s".formatted(x + 2, z + 1, (x + z) % 12 == 0 ? "oak_leaves[persistent=true]" : "stone_bricks"));
            }
        }

        stand(0.5, -50, -10.5, 0, 25);
    }

    /** What ray tracing is measured with. */
    private record Budget(String name, int lights, int distance, boolean onlyEdges) {
        void apply() {
            VibrancySettings.maxRayTracedLights = lights;
            VibrancySettings.rayTracedLightDistance = distance;
            VibrancySettings.raysOnlyAtShadowEdges = onlyEdges;
        }
    }

    private static List<Budget> budgets() {
        int lights = VibrancySettings.maxRayTracedLights;
        int distance = VibrancySettings.rayTracedLightDistance;
        return List.of(
                new Budget("no limits", 400, 256, false),
                new Budget("default lights, all rays", lights, distance, false),
                new Budget("no light limit, only edges", 400, 256, true),
                new Budget("defaults", lights, distance, true),
                new Budget("low", 8, 24, true));
    }

    private void rounds(String scene) {
        rayTracing(true);
        picture(scene.replace(' ', '-') + "-traced");
        checks.put("structure, " + scene, describe());
        rayTracing(false);
        picture(scene.replace(' ', '-') + "-maps");
        List<Budget> budgets = budgets();
        Budget defaults = budgets.get(3);
        String chosen = System.getProperty("vibrancy.qa.budget", "");

        for (int round = 0; round < Integer.getInteger("vibrancy.qa.rounds", 5); round++) {
            measure(scene + ", without block light " + round, () -> VibrancySettings.raytracedLightsEnabled = false);
            VibrancySettings.raytracedLightsEnabled = true;
            rayTracing(false);
            measure(scene + ", shadow maps " + round, () -> { });
            rayTracing(true);

            for (Budget budget : budgets) {
                if (!budget.name().contains(chosen)) {
                    continue;
                }

                budget.apply();
                settle();
                measure(scene + ", ray tracing with " + budget.name() + " " + round, () -> { });
            }

            defaults.apply();
        }
    }

    private void measure(String name, Runnable setup) {
        context.runOnClient(client -> setup.run());
        context.waitTicks(20);
        long[] start = context.computeOnClient(client -> {
            GpuTimer.start();
            return new long[] {System.nanoTime(), frames};
        });
        context.waitTicks(60);
        double pass = context.computeOnClient(client -> GpuTimer.stop());
        long[] end = context.computeOnClient(client -> new long[] {System.nanoTime(), frames});
        checks.put("frame time, " + name, "%.3f ms, render pass %.3f ms (%d frames)".formatted((end[0] - start[0]) / 1e6 / (end[1] - start[1]), pass, end[1] - start[1]));
    }

    /** The same picture with both, at normal and at four times the strength. */
    private void compare(String name) {
        for (boolean on : new boolean[] {false, true}) {
            rayTracing(on);
            picture(name + (on ? "-traced" : "-maps"));
            context.runOnClient(client -> VibrancySettings.raytracedLightBrightness = 4);
            context.waitTicks(2);
            picture(name + (on ? "-strong-traced" : "-strong-maps"));

            if (on) {
                VibrancySettings.raysOnlyAtShadowEdges = false;
                context.waitTicks(2);
                picture(name + "-strong-every-ray");
                // how much moving textures and flickering differ by on their own
                context.waitTicks(2);
                picture(name + "-strong-every-ray-again");
                VibrancySettings.raysOnlyAtShadowEdges = true;
                settle();
            }

            context.runOnClient(client -> VibrancySettings.raytracedLightBrightness = 1);
        }
    }

    private void rayTracing(boolean on) {
        context.runOnClient(client -> VibrancySettings.hardwareRayTracing = on);
        context.waitTicks(10);

        if (on) {
            settle();
        }
    }

    private void settle() {
        context.waitTicks(5);

        if (VibrancySettings.hardwareRayTracing) {
            for (int i = 0; i < 60 && !context.computeOnClient(client -> RayTracing.isSettled()); i++) {
                context.waitTicks(5);

                if (i % 20 == 19) {
                    checks.put("state after waiting " + (i + 1) * 5 + " ticks, " + checks.size(), describe());
                }
            }

            context.runOnClient(client -> {
                // bounced light follows the lava in the Nether, which flows on for minutes
                if (!RayTracing.isSettled() && VibrancySettings.globalIllumination != GlobalIllumination.RAY_TRACED) {
                    throw new AssertionError("ray tracing never settled: " + RayTracing.describe());
                }
            });
            context.waitTicks(3);
            // lights change between shadow maps and rays over half a second
            context.waitFor(client -> BlockLightRenderer.INSTANCE.getVisible().stream()
                    .allMatch(light -> light.getTracedShare() == null || light.getTracedShare() == 0 || light.getTracedShare() == 1), 100);
        }

        context.waitTicks(3);
    }

    private boolean allRayTraced() {
        return context.computeOnClient(client -> !BlockLightRenderer.INSTANCE.getVisible().isEmpty() && RayTracing.isActive()
                && BlockLightRenderer.INSTANCE.getVisible().stream().allMatch(light -> BlockLightRenderer.INSTANCE.getShadows().isReady(light)));
    }

    private String describe() {
        return context.computeOnClient(client -> RayTracing.describe());
    }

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
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
    }

    private void picture(String name) {
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(true));
        context.takeScreenshot(name);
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
