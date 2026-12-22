package com.thenathe.vibrancyvulkanized.qa;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.terraformersmc.modmenu.ModMenu;
import com.thenathe.vibrancyvulkanized.GlobalIllumination;
import com.thenathe.vibrancyvulkanized.VanillaLightMode;
import com.thenathe.vibrancyvulkanized.VibrancySettings;
import com.thenathe.vibrancyvulkanized.config.SettingCategory;
import com.thenathe.vibrancyvulkanized.config.screen.VibrancyConfigScreen;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.DrawMode;
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps;
import com.thenathe.vibrancyvulkanized.render.SkyShadowMapProvider;
import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.typho.vibrancy.BlockLightType;
import net.typho.vibrancy.SkyLight;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.storage.RaytracedLight;
import net.typho.vibrancy.storage.SubtleLightStorage;
import net.typho.vibrancy.util.ShadowMap;
import org.joml.Matrix4f;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds a small scene for every feature in a flat world, checks the renderer's counters and takes pictures. */
public final class VibrancyQa implements FabricClientGameTest {
    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private ClientGameTestContext context;
    private TestSingleplayerContext game;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        String scenario = System.getProperty("vibrancy.qa.scenario", "all");

        // RayTracingQa's, AmbientQa's, ShadingQa's, TimingQa's and ReadmeQa's
        if (scenario.startsWith("rt") || scenario.startsWith("ambient") || scenario.startsWith("shading") || scenario.equals("timing") || scenario.equals("readme")) {
            return;
        }

        String[] size = System.getProperty("vibrancy.qa.size", "854x480").split("x");
        String drawMode = System.getProperty("vibrancy.qa.drawMode");

        try {
            context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            checks.put("device", context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo().toString()));

            if (drawMode != null) {
                context.runOnClient(client -> DrawMode.setCurrent(DrawMode.valueOf(drawMode)));
            }

            checks.put("draw mode", context.computeOnClient(client -> DrawMode.getCurrent().name()));
            game = context.worldBuilder()
                    .setUseConsistentSettings(!scenario.equals("travel") && !scenario.equals("beside"))
                    .adjustSettings(settings -> settings.setSeed("26"))
                    .create();
            game.getConnection().waitForChunksRender();
            command("gamerule advance_time false");
            command("gamerule advance_weather false");
            command("gamerule spawn_mobs false");
            command("gamerule random_tick_speed 0");
            command("gamemode spectator @a");
            command("gamerule send_command_feedback false");
            command("kill @e[type=!player]");

            if (scenario.equals("bench")) {
                bench();
            } else if (scenario.equals("travel")) {
                travel();
            } else if (scenario.equals("settings")) {
                look();
                endFlash();
                configScreen();
                packs();
            } else if (scenario.equals("surfaces")) {
                surfaces("");
                improvedTransparency(true);
                surfaces("-improved");
                improvedTransparency(false);
                noon();
                fog();
            } else if (scenario.equals("details")) {
                details();
                lightLimit();
            } else if (scenario.equals("vanilla-light")) {
                vanillaLight();
            } else if (scenario.equals("master-off")) {
                masterOff();
            } else if (scenario.equals("mobs")) {
                mobs();
            } else if (scenario.equals("lifetime")) {
                partsOfTheVolume();
                frozenTime();
                leaveLevel();
            } else if (scenario.equals("offenders")) {
                offenders();
            } else if (scenario.equals("crowd")) {
                crowd();
            } else if (scenario.equals("beside")) {
                beside();
            } else {
                blockLights();
                tint();
                entities();
                animated();
                subtle();
                sky();
                endFlash();
                reload();
                debugScreen();
                look();
                configScreen();
            }

            game.close();
        } catch (Throwable problem) {
            problem.printStackTrace();
            check("finished without an exception", false, problem);
        }

        write();
    }

    private void blockLights() {
        command("time set midnight");
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 6 torch");
        command("fill 2 -60 6 2 -59 6 oak_fence");
        command("setblock -2 -60 7 oak_stairs");
        command("setblock -1 -60 8 ladder[facing=north]");
        command("setblock 1 -60 8 stone_brick_wall");
        command("setblock -3 -60 5 oak_leaves[persistent=true]");
        command("setblock 4 -60 8 soul_torch");
        stand(0.5, -57.5, -1.5, 0, 22);
        both("block-light");
        check("lights rendered", BlockLightRenderer.INSTANCE.getRendered() == 2, BlockLightRenderer.INSTANCE.getRendered());

        command("setblock 0 -59 5 stone");
        command("setblock -2 -60 7 air");
        context.waitTicks(10);
        picture("block-light-after-change");

        command("setblock 4 -60 8 air");
        context.waitTicks(10);
        check("a removed light is gone", BlockLightRenderer.INSTANCE.getTotal() == 1 && RaytracedLight.Companion.getCount() == 1,
                BlockLightRenderer.INSTANCE.getTotal() + "/" + RaytracedLight.Companion.getCount());

        // across the borders of chunks and sections, and below zero
        clear();
        command("setblock -1 -60 15 torch");
        command("setblock 1 -60 17 stone");
        command("setblock -3 -60 14 stone");
        stand(-0.5, -53, 8.5, 0, 45);
        both("block-light-borders");
    }

    private void tint() {
        clear();
        command("setblock 0 -60 6 torch");
        command("fill -3 -60 8 -2 -59 8 red_stained_glass");
        command("fill -1 -60 8 0 -59 8 lime_stained_glass");
        command("fill 1 -60 8 2 -59 8 blue_stained_glass_pane");
        command("fill -8 -60 12 8 -55 12 white_concrete");
        stand(0.5, -56, 0.5, 0, 25);
        both("tint");
    }

    private void entities() {
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 5 torch");
        command("setblock 3 -60 7 chest");
        command("summon armor_stand -1.5 -60 7.5 {NoGravity:1b,ShowArms:1b,equipment:{chest:{id:\"iron_chestplate\"},head:{id:\"diamond_helmet\"}}}");
        command("summon pig 1.5 -60 7.5 {NoAI:1b,Rotation:[90f,0f]}");
        stand(0.5, -57.5, -1.5, 0, 22);
        both("entities");
        check("entity shadow maps", EntityShadowMaps.INSTANCE.getCount() == 1, EntityShadowMaps.INSTANCE.getCount());
        command("kill @e[type=!player]");
        command("setblock 3 -60 7 air");
        context.waitTicks(30);
        command("kill @e[type=!player]"); // what they dropped
        context.waitTicks(10);
        check("entity shadows end with their source", EntityShadowMaps.INSTANCE.getCount() == 0, EntityShadowMaps.INSTANCE.getCount());
        picture("entities-gone");

        // the player isn't drawn in first person, but still has a shadow
        command("gamemode creative @a");
        command("setblock 0 -60 5 air");
        command("setblock 0 -60 0 torch");
        stand(0.5, -60, 3.5, 0, 0);
        both("player-shadow");
        command("gamemode spectator @a");
    }

    private void animated() {
        clear();
        command("fill -6 -60 3 6 -60 12 white_concrete");
        command("fill -5 -60 4 5 -60 11 water");
        command("setblock 0 -57 7 stone");
        command("setblock 0 -58 7 lantern[hanging=true]");
        command("fill -6 -59 12 6 -55 12 white_concrete");
        stand(0.5, -56, 0.5, 0, 30);
        both("water-1");
        int before = lightUpdates();
        context.waitTicks(20);
        int updates = lightUpdates() - before;
        check("moving water updates the light about once per tick", updates >= 10 && updates <= 22, updates);
        picture("water-2");
    }

    private int lightUpdates() {
        return context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream().mapToInt(light -> light.numUpdates).sum());
    }

    private void subtle() {
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock -4 -60 8 redstone_torch");
        command("setblock -1 -60 8 sea_lantern");
        command("setblock 1 -60 8 magma_block");
        command("setblock 4 -60 15 redstone_block");
        command("setblock 4 -60 8 deepslate_redstone_ore[lit=true]");
        command("setblock 6 -60 8 brewing_stand");
        stand(0.5, -57.5, 1.5, 0, 25);
        both("subtle");
        check("subtle sections rendered", SubtleLightStorage.INSTANCE.getRendered() > 0, SubtleLightStorage.INSTANCE.getRendered());
        clear();
        context.waitTicks(10);
        check("subtle sections are removed", SubtleLightStorage.sections.isEmpty(), SubtleLightStorage.sections.size());
    }

    private void sky() {
        clear();
        command("fill -4 -60 8 -4 -55 8 stone_bricks");
        command("fill -2 -56 6 2 -56 10 oak_planks");
        command("fill 3 -56 6 5 -56 10 yellow_stained_glass");
        command("setblock 0 -60 12 oak_log");
        command("fill -1 -59 11 1 -58 13 oak_leaves[persistent=true]");
        command("summon pig 6.5 -60 5.5 {NoAI:1b}");
        command("fill 7 -60 9 7 -60 12 oak_fence");
        stand(0.5, -53, -3.5, 0, 35);

        command("time set 3000");
        both("sky-morning");
        check("sky light rendered", SkyLight.INSTANCE.isRendered(), "");
        command("time set noon");
        both("sky-noon");
        command("time set 11500");
        both("sky-evening");
        command("time set 18000");
        both("sky-moon");
        command("time set 3000");
        command("weather rain");
        context.waitTicks(130);
        both("sky-rain");
        command("weather clear");
        context.waitTicks(130);

        int before = ((SkyShadowMapProvider) SkyLight.INSTANCE.getShadows()).getUpdates();
        context.waitTicks(40);
        int updates = ((SkyShadowMapProvider) SkyLight.INSTANCE.getShadows()).getUpdates() - before;
        check("the sky map is kept while nothing changes", updates == 0, updates);
        command("kill @e[type=!player]");
    }

    private void endFlash() {
        command("execute in minecraft:the_end run tp @a 0.5 80 -20.5 0 35");
        context.waitTicks(60);
        command("execute in minecraft:the_end run fill -8 63 -8 8 63 8 end_stone");
        command("execute in minecraft:the_end run fill -3 64 -2 -1 70 -2 obsidian");
        command("execute in minecraft:the_end run fill 3 64 2 3 68 4 purple_stained_glass");
        float intensity = 0;

        for (int time = 0; time < 1200 && intensity < 0.9f; time += 25) {
            command("execute in minecraft:the_end run time set " + time);
            context.waitTicks(4);
            intensity = context.computeOnClient(client -> client.level.endFlashState() == null ? -1 : client.level.endFlashState().getIntensity(1));
        }

        check("found an End flash", intensity >= 0.9f, intensity);
        both("end-flash");
        check("End flash rendered", SkyLight.INSTANCE.isRendered(), "");
        VibrancySettings.hideEndFlash = false;
        context.waitTicks(4);
        picture("end-flash-both");
        VibrancySettings.hideEndFlash = true;
        command("execute in minecraft:overworld run tp @a 0.5 -57.5 0.5 0 25");
        context.waitTicks(60);
        game.getConnection().waitForChunksRender();
    }

    /** Moves through generated terrain and checks that nothing is left behind. */
    private void travel() {
        command("time set 2000");
        int[][] places = {{0, 0}, {40, 30}, {300, 0}, {330, 50}, {2000, -1500}, {0, 0}};

        for (int i = 0; i < places.length; i++) {
            command("execute positioned %d 0 %d run spreadplayers ~ ~ 0 1 false @a".formatted(places[i][0], places[i][1]));
            context.waitTicks(10);
            command("execute as @a at @s run tp @s ~ ~12 ~ 30 35");
            command("execute at @a run setblock ~ ~-11 ~4 torch");
            context.waitTicks(80);
            game.getConnection().waitForChunksRender();
            context.waitTicks(20);
            both("travel-" + i);
            int total = BlockLightRenderer.INSTANCE.getTotal();
            check("only lights of loaded regions exist, " + i, total == RaytracedLight.Companion.getCount(), total + "/" + RaytracedLight.Companion.getCount());
            checks.put("maps and lights, " + i, ShadowMap.Companion.getCount() + " maps, " + total + " lights");
        }
    }

    /** Reloading resources rebuilds every region, atlas and light. */
    private void reload() {
        blockLightsAgain();
        context.runOnClient(client -> client.reloadResourcePacks());
        context.waitTicks(100);
        game.getConnection().waitForChunksRender();
        context.waitTicks(20);
        picture("after-reload");
        check("no lights left over from before the reload", BlockLightRenderer.INSTANCE.getTotal() == 1 && RaytracedLight.Companion.getCount() == 1,
                BlockLightRenderer.INSTANCE.getTotal() + "/" + RaytracedLight.Companion.getCount());
    }

    private void blockLightsAgain() {
        clear();
        command("time set midnight");
        command("setblock 0 -60 6 torch");
        command("setblock 1 -60 7 stone");
        stand(0.5, -57.5, 0.5, 0, 25);
        context.waitTicks(10);
        picture("before-reload");
    }

    /** Average frame times with the mod on and off in one session. Needs an uncapped frame rate. */
    private void bench() {
        command("time set 3000");
        clear();

        for (int x = -24; x <= 24; x += 6) {
            for (int z = 0; z <= 48; z += 6) {
                command("setblock %d -60 %d torch".formatted(x, z));
                command("setblock %d -60 %d stone_bricks".formatted(x + 2, z + 1));
            }
        }

        stand(0.5, -50, -10.5, 0, 25);
        context.waitTicks(100);

        for (int round = 0; round < 3; round++) {
            measure("off " + round, () -> VibrancySettings.enabled = false);
            measure("all " + round, () -> VibrancySettings.enabled = true);
            measure("block lights only " + round, () -> VibrancySettings.skyLightEnabled = false);
            VibrancySettings.skyLightEnabled = true;
            measure("all, sky map drawn every frame " + round, () -> redrawSkyMap = true);
            redrawSkyMap = false;
        }

        picture("bench");

        command("fill -24 -61 0 24 -62 40 water");
        command("fill -24 -60 0 24 -60 48 air");

        for (int x = -20; x <= 20; x += 8) {
            command("setblock %d -60 -4 torch".formatted(x));
            command("setblock %d -60 20 torch".formatted(x + 4));
            command("setblock %d -61 20 stone".formatted(x + 4));
            command("setblock %d -60 20 torch".formatted(x + 4));
            command("summon cow %d -60 -2 {NoAI:1b}".formatted(x));
            command("summon slime %d -60 -6 {NoAI:1b,Size:1}".formatted(x));
        }

        context.waitTicks(60);

        for (int round = 0; round < 3; round++) {
            measure("water and animals, off " + round, () -> VibrancySettings.enabled = false);
            measure("water and animals, all " + round, () -> VibrancySettings.enabled = true);
            measure("water and animals, no light on water " + round, () -> VibrancySettings.translucentLightEnabled = false);
            VibrancySettings.translucentLightEnabled = true;
            measure("water and animals, no sky light on entities " + round, () -> VibrancySettings.skyLightOnEntities = false);
            VibrancySettings.skyLightOnEntities = true;
        }

        picture("bench-water");
    }

    private void measure(String name, Runnable setup) {
        context.runOnClient(client -> setup.run());
        context.waitTicks(20);
        long[] start = context.computeOnClient(client -> new long[] {System.nanoTime(), frames});
        context.waitTicks(100);
        long[] end = context.computeOnClient(client -> new long[] {System.nanoTime(), frames});
        checks.put("frame time, " + name, "%.3f ms (%d frames)".formatted((end[0] - start[0]) / 1e6 / (end[1] - start[1]), end[1] - start[1]));
    }

    private static long frames;
    private static boolean redrawSkyMap;

    private static boolean steadyBlockLight;

    static {
        // the game's block light flickers at random, pictures could never be the same
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (steadyBlockLight) {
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
        LevelRenderEvents.AFTER_RENDER_PASS.register(c -> {
            frames++;

            if (redrawSkyMap) {
                forgetSkyMap();
            }
        });
    }

    /** Makes the terrain look unlike the last drawn, so that the comparison doesn't need a setting in the mod. */
    private static void forgetSkyMap() {
        try {
            var matrix = SkyShadowMapProvider.class.getDeclaredField("drawnMatrix");
            matrix.setAccessible(true);
            ((Matrix4f) matrix.get(SkyLight.INSTANCE.getShadows())).zero();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The F3 entry and the preview of a light's shadow map while looking at it. */
    private void debugScreen() {
        blockLightsAgain();
        command("setblock 0 -60 8 red_stained_glass");
        command("gamemode creative @a");
        command("tp @a 0.5 -58 3.5 0 47");
        context.waitTicks(20);
        context.runOnClient(client -> {
            client.debugEntries.setStatus(Vibrancy.debugInfo, DebugScreenEntryStatus.IN_OVERLAY);
            client.debugEntries.setOverlayVisible(true);
        });
        context.waitTicks(10);
        picture("debug-screen");
        context.runOnClient(client -> client.debugEntries.setOverlayVisible(false));
        command("gamemode spectator @a");
    }

    /** Entity models with and without the game's shading of their sides. */
    private void look() {
        command("time set noon");
        clear();
        command("summon pig -1.5 -60 5.5 {NoAI:1b,Rotation:[60f,0f]}");
        command("summon iron_golem 1.5 -60 6.5 {NoAI:1b,Rotation:[150f,0f]}");
        command("setblock 0 -60 4 chest");
        stand(0.5, -59, 1.5, 0, 10);
        VibrancySettings.skyLightEnabled = false;
        VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED;
        context.waitTicks(5);
        picture("shading-removed");
        VibrancySettings.removeFaceShading = false;
        context.waitTicks(5);
        picture("shading-kept");
        VibrancySettings.removeFaceShading = true;
        VibrancySettings.enabled = false;
        context.waitTicks(5);
        picture("shading-mod-off");
        VibrancySettings.enabled = true;
        VibrancySettings.skyLightEnabled = true;
    }

    /** Opens every page and changes settings with the keyboard only, the way a player would. */
    private void configScreen() {
        Path file = Path.of("config/vibrancy_vulkanized.json");
        
        // runs can be started with ray tracing chosen
        if (!VibrancySettings.hardwareRayTracing) {
            check("nothing is saved before something is changed", !Files.exists(file), "");
        }

        openConfigScreen();

        for (SettingCategory category : SettingCategory.values()) {
            picture("config-" + category.getKey());
            context.getInput().setCursorPos(context.computeOnClient(client -> client.getWindow().getScreenWidth() / 2.0), 200);
            context.getInput().scroll(-50);
            context.waitTicks(2);
            picture("config-" + category.getKey() + "-end");
            context.getInput().pressKey(InputConstants.KEY_RIGHT);
            context.waitTicks(2);
        }

        // the last page is greyed out where ray tracing isn't possible, and its tooltip says why
        for (int i = 0; i < SettingCategory.values().length - 1; i++) {
            context.getInput().pressKey(InputConstants.KEY_RIGHT);
        }

        context.waitTicks(2);
        context.getInput().setCursorPos(context.computeOnClient(client -> client.getWindow().getScreenWidth() / 2.0), 75);
        context.waitTicks(20);
        picture("config-unavailable");
        context.getInput().setCursorPos(0, 0);

        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        openConfigScreen();
        firstSetting();
        context.waitTicks(2);
        picture("config-focus");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(2);
        picture("config-changed");
        check("nothing changes before Done", VibrancySettings.enabled, "");
        context.clickScreenButton("gui.done");
        context.waitTicks(2);
        check("the mod can be switched off", !VibrancySettings.enabled && read(file).contains("\"general.modEnabled\": false"), read(file));

        openConfigScreen();
        context.clickScreenButton("config.vibrancy.reset_all");
        context.clickScreenButton("gui.done");
        context.waitTicks(2);
        check("everything can be reset", VibrancySettings.enabled && !read(file).contains("general"), read(file));

        openConfigScreen();
        firstSetting();
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(2);
        check("Escape changes nothing", VibrancySettings.enabled && context.computeOnClient(client -> client.gui.screen() == null), read(file));

        openConfigScreen();
        context.getInput().pressKey(InputConstants.KEY_RIGHT);
        firstSetting();
        context.getInput().pressKey(InputConstants.KEY_DOWN);
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.getInput().pressKey(InputConstants.KEY_RIGHT);
        context.getInput().pressKey(InputConstants.KEY_RIGHT);
        context.waitTicks(2);
        picture("config-slider");
        context.clickScreenButton("gui.done");
        context.waitTicks(2);
        check("a slider moves in steps", VibrancySettings.raytracedLightBrightness == 1.1f, VibrancySettings.raytracedLightBrightness + " " + read(file));
        VibrancySettings.raytracedLightBrightness = 1;

        openConfigScreen();
        firstSetting();

        // past two settings and a heading
        for (int i = 0; i < 4; i++) {
            context.getInput().pressKey(InputConstants.KEY_DOWN);
        }

        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(2);
        picture("config-smooth");
        context.clickScreenButton("gui.done");
        context.waitTicks(5);
        check("the screen turns on smooth vanilla light", VibrancySettings.vanillaLight == VanillaLightMode.SMOOTH && AmbientLight.INSTANCE.isSmooth(), read(file));
        VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED;
        context.waitTicks(5);
        check("and it can be turned off again", !AmbientLight.INSTANCE.isSmooth(), "");

        if (FabricLoader.getInstance().isModLoaded("modmenu")) {
            context.setScreen(() -> ModMenu.getConfigScreen("vibrancy_vulkanized", null));
            check("Mod Menu opens the screen", context.computeOnClient(client -> client.gui.screen() instanceof VibrancyConfigScreen), "");
            context.setScreen(() -> null);
        }
    }

    private void openConfigScreen() {
        context.getInput().pressKey(InputConstants.KEY_F7);
        context.waitForScreen(VibrancyConfigScreen.class);
        // the arrow keys change the page while the tabs have the focus
        context.getInput().pressKey(InputConstants.KEY_TAB);
        context.waitTicks(2);
    }

    /** Down from the tabs, past the heading. */
    private void firstSetting() {
        context.getInput().pressKey(InputConstants.KEY_DOWN);
        context.getInput().pressKey(InputConstants.KEY_DOWN);
        context.waitTicks(2);
    }

    /** Needs qa/legacy_pack and the glowing ores pack, switched on since the client was started. */
    private void packs() {
        clear();
        command("time set midnight");
        command("setblock -2 -60 6 diamond_ore");
        command("setblock 0 -60 6 gold_ore");
        command("setblock 3 -60 6 red_candle[candles=3,lit=true]");
        command("setblock 4 -60 7 stone");
        stand(0.5, -57.5, 0.5, 0, 25);
        both("legacy-packs");
        check("ores of an old pack glow", BlockLightType.Subtle.registry.containsKey(Blocks.DIAMOND_ORE.defaultBlockState()), BlockLightType.Subtle.registry.size());
        check("an old file for a tag replaces the light of candles", BlockLightRenderer.INSTANCE.getTotal() == 1, BlockLightRenderer.INSTANCE.getTotal());
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException problem) {
            return problem.toString();
        }
    }

    private void improvedTransparency(boolean enabled) {
        context.runOnClient(client -> client.options.improvedTransparency().set(enabled));
        context.waitTicks(20);
        game.getConnection().waitForChunksRender();
    }

    /** Light on and through water, glass and translucent entities. */
    private void surfaces(String suffix) {
        command("time set midnight");
        clear();
        command("fill -8 -61 2 8 -64 14 sand");
        command("fill -7 -61 3 7 -63 13 water");
        command("fill -8 -60 14 8 -56 14 white_concrete");
        command("setblock 0 -57 8 lantern[hanging=true]");
        command("setblock 0 -56 8 stone");
        stand(0.5, -56, -1.5, 0, 35);
        both("lake-night" + suffix);
        command("setblock 0 -57 8 air");
        command("setblock 0 -56 8 air");
        command("setblock -3 -63 7 sea_lantern");
        command("time set 4000");
        both("lake-day" + suffix);
        command("fill -8 -61 2 8 -64 14 dirt");

        command("time set midnight");
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 5 torch");
        command("fill -5 -60 8 -3 -58 8 red_stained_glass");
        command("fill -2 -60 3 -1 -59 3 light_blue_stained_glass");
        command("fill 2 -60 3 3 -59 3 yellow_stained_glass_pane");
        command("summon slime 4.5 -60 8 {NoAI:1b,Size:2,Rotation:[180f,0f]}");
        command("summon oak_boat 0 -60 9 {Rotation:[90f,0f]}");
        stand(0.5, -57, -2.5, 0, 22);
        both("glass" + suffix);
        command("kill @e[type=!player]");
    }

    /** Pale blocks in full sunlight, and entities next to them. */
    private void noon() {
        clear();
        command("fill -8 -61 0 -4 -61 14 sand");
        command("fill -3 -61 0 0 -61 14 smooth_stone");
        command("fill 1 -61 0 4 -61 14 grass_block");
        command("fill 5 -61 0 8 -61 14 white_concrete");
        command("fill -6 -60 9 -6 -58 9 sandstone");
        command("fill -2 -60 9 -2 -58 9 stone_bricks");
        command("fill 2 -60 9 2 -58 9 oak_log");
        command("fill 6 -60 9 6 -58 9 quartz_block");
        command("fill -8 -56 11 8 -56 14 oak_planks");
        command("summon cow -4 -60 6 {NoAI:1b,Rotation:[120f,0f]}");
        command("summon armor_stand 0.5 -60 6 {NoGravity:1b,ShowArms:1b,Rotation:[200f,0f],equipment:{chest:{id:\"iron_chestplate\"},head:{id:\"diamond_helmet\"}}}");
        command("summon slime 4 -60 6 {NoAI:1b,Size:2,Rotation:[180f,0f]}");
        command("summon cow 4 -60 13 {NoAI:1b,Rotation:[120f,0f]}");
        stand(0.5, -55.5, -3.5, 0, 32);
        command("time set noon");
        both("noon");
        command("time set 3000");
        both("morning");
        command("kill @e[type=!player]");
    }

    /** Lights further away than the fog. */
    private void fog() {
        command("time set midnight");
        clear();

        for (int z = 4; z <= 60; z += 8) {
            command("setblock 0 -60 %d torch".formatted(z));
            command("setblock 3 -60 %d stone".formatted(z + 1));
        }

        stand(0.5, -56, 0.5, 0, 10);
        both("fog");
        command("fill -30 -60 -12 30 -53 62 air");
    }

    private void with(Runnable set, Runnable reset, String name) {
        context.runOnClient(client -> set.run());
        context.waitTicks(4);
        picture(name);
        context.runOnClient(client -> reset.run());
        context.waitTicks(4);
    }

    /** Subtle lights, entity shadows and highlights, and the settings that turn them off. */
    private void details() {
        command("time set midnight");
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock -5 -60 8 redstone_torch");
        command("setblock -2 -60 8 sea_lantern");
        command("setblock 0 -60 11 magma_block");
        command("setblock 2 -60 7 redstone_block");
        command("setblock 4 -60 6 candle[lit=true]");
        command("setblock 5 -60 8 candle[lit=true,candles=4]");
        command("fill 6 -60 10 6 -59 10 stone");
        command("setblock 7 -60 10 redstone_torch");
        stand(0.5, -57.5, 1.5, 0, 25);
        both("subtle");
        check("subtle sections rendered", SubtleLightStorage.INSTANCE.getRendered() > 0, SubtleLightStorage.INSTANCE.getRendered());

        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 5 torch");
        command("summon slime 3.5 -60 8 {NoAI:1b,Size:2,Rotation:[180f,0f]}");
        command("summon armor_stand -1.5 -60 7.5 {NoGravity:1b,ShowArms:1b,Rotation:[180f,0f],equipment:{chest:{id:\"iron_chestplate\"},head:{id:\"iron_helmet\"},legs:{id:\"golden_leggings\"}}}");
        command("summon cow -5 -60 7 {NoAI:1b,Rotation:[180f,0f]}");
        stand(0.5, -57.5, -1.5, 0, 22);
        both("entities");
        with(() -> VibrancySettings.specularEnabled = false, () -> VibrancySettings.specularEnabled = true, "entities-no-specular");
        with(() -> VibrancySettings.hideVanillaEntityShadows = false, () -> VibrancySettings.hideVanillaEntityShadows = true, "entities-vanilla-shadows");
        command("setblock 0 -60 5 air");
        command("time set 3000");
        both("entities-day");
        with(() -> VibrancySettings.skyLightOnEntities = false, () -> VibrancySettings.skyLightOnEntities = true, "entities-day-no-sky-light");
        command("fill -8 -56 4 8 -56 12 stone");
        command("time set midnight");
        context.waitTicks(20);
        picture("entities-unlit");
        command("fill -8 -56 4 8 -56 12 air");
        command("kill @e[type=!player]");
    }

    private void lightLimit() {
        clear();

        for (int x = -6; x <= 6; x += 3) {
            for (int z = 2; z <= 18; z += 4) {
                command("setblock %d -60 %d lantern".formatted(x, z));
            }
        }

        stand(0.5, -54, -3.5, 0, 28);
        context.waitTicks(10);
        picture("limit-off");
        context.runOnClient(client -> VibrancySettings.maxRaytracedLights = 12);
        context.waitTicks(3);
        picture("limit-fading");
        context.waitTicks(30);
        picture("limit-12");
        check("the limit holds", BlockLightRenderer.INSTANCE.getRendered() <= 12, BlockLightRenderer.INSTANCE.getRendered());
        List<Float> fades = context.computeOnClient(client -> BlockLightRenderer.INSTANCE.getVisible().stream().map(RaytracedLight::getLimitFade).toList());
        check("the last light is nearly gone", fades.getFirst() == 1 && fades.getLast() < 0.6f, fades);
        checks.put("fades", fades.toString());
        context.runOnClient(client -> VibrancySettings.maxRaytracedLights = 400);
    }

    /** The game's light alone, as it is and smoothed. Nothing in here has an animated texture, so that pictures can be compared. */
    private void vanillaLight() {
        steadyBlockLight = true;
        context.runOnClient(client -> client.options.vignette().set(false));
        command("time set midnight");
        clear();
        command("fill -8 -60 14 8 -54 14 white_concrete");
        command("fill -8 -60 2 -8 -54 14 white_concrete");
        command("setblock -5 -60 10 glowstone");
        command("setblock 3 -60 7 shroomlight");
        command("fill 0 -60 9 0 -58 13 stone_bricks");
        command("fill 4 -60 10 6 -60 12 oak_stairs");
        command("setblock 1 -60 5 smooth_stone_slab");
        command("setblock 2 -60 4 short_grass");
        command("setblock 5 -60 5 oak_fence");
        command("fill -5 -61 3 -2 -61 6 glass");
        stand(0.5, -56, -1.5, 0, 25);
        context.runOnClient(client -> {
            VibrancySettings.raytracedLightsEnabled = false;
            VibrancySettings.subtleLightsEnabled = false;
            VibrancySettings.skyLightEnabled = false;
        });
        context.waitTicks(20);
        vanillaLightPicture("vanilla-unchanged", true, false);
        vanillaLightPicture("vanilla-smooth", true, true);
        vanillaLightPicture("vanilla-master-off", false, true);
        vanillaLightPicture("vanilla-unchanged-again", true, false);
        command("time set noon");
        command("fill -8 -55 8 8 -55 13 stone");
        vanillaLightPicture("vanilla-day-unchanged", true, false);
        vanillaLightPicture("vanilla-day-smooth", true, true);
        int block = context.computeOnClient(client -> client.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, new BlockPos(3, -60, 6)));
        check("the light level itself is unchanged", block == 14, block);

        context.runOnClient(client -> {
            VibrancySettings.raytracedLightsEnabled = true;
            VibrancySettings.subtleLightsEnabled = true;
            VibrancySettings.skyLightEnabled = true;
        });
        command("time set midnight");
        vanillaLightPicture("all-lights-smooth", true, true);
        vanillaLightPicture("all-lights-unchanged", true, false);
    }

    private void vanillaLightPicture(String name, boolean enabled, boolean smooth) {
        context.runOnClient(client -> {
            VibrancySettings.enabled = enabled;
            VibrancySettings.vanillaLight = smooth ? VanillaLightMode.SMOOTH : VanillaLightMode.UNCHANGED;
        });
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
        context.waitTicks(40);
        picture(name);
    }

    /** Nothing that can be set may show while the mod is off. Nothing in here moves, so that pictures can be compared. */
    private void masterOff() {
        steadyBlockLight = true;
        context.runOnClient(client -> client.options.vignette().set(false));
        clear();
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock -3 -60 9 glowstone");
        command("fill -4 -60 8 -4 -59 10 red_stained_glass");
        command("setblock 2 -60 10 sea_lantern");
        command("setblock 0 -60 6 torch");
        command("setblock 6 -60 8 redstone_block");
        command("fill 5 -60 10 6 -60 11 oak_stairs");
        command("summon cow -1.5 -60 7.5 {NoAI:1b,Rotation:[120f,0f]}");
        command("summon iron_golem 3.5 -60 8 {NoAI:1b,Rotation:[200f,0f]}");
        command("summon armor_stand 1.5 -60 7.5 {NoGravity:1b,equipment:{chest:{id:\"iron_chestplate\"}}}");
        stand(0.5, -57.5, -0.5, 0, 22);
        command("tick freeze");

        for (String time : List.of("midnight", "noon")) {
            command("time set " + time);
            context.runOnClient(client -> VibrancySettings.enabled = false);
            context.waitTicks(40);
            byte[] vanilla = still("off-" + time);
            compareWhileOff(vanilla, time, "highlights", () -> VibrancySettings.specularEnabled = false, () -> VibrancySettings.specularEnabled = true);
            compareWhileOff(vanilla, time, "sharpness", () -> VibrancySettings.specularExponent = 4, () -> VibrancySettings.specularExponent = 1);
            compareWhileOff(vanilla, time, "round-shadows", () -> VibrancySettings.hideVanillaEntityShadows = false, () -> VibrancySettings.hideVanillaEntityShadows = true);
            compareWhileOff(vanilla, time, "light-on-entities", () -> VibrancySettings.skyLightOnEntities = false, () -> VibrancySettings.skyLightOnEntities = true);
            compareWhileOff(vanilla, time, "light-on-water", () -> VibrancySettings.translucentLightEnabled = false, () -> VibrancySettings.translucentLightEnabled = true);
            compareWhileOff(vanilla, time, "face-shading", () -> VibrancySettings.removeFaceShading = false, () -> VibrancySettings.removeFaceShading = true);
            compareWhileOff(vanilla, time, "smooth", () -> VibrancySettings.vanillaLight = VanillaLightMode.SMOOTH, () -> {});
            compareWhileOff(vanilla, time, "global-illumination", () -> VibrancySettings.globalIllumination = GlobalIllumination.ON, () -> VibrancySettings.globalIllumination = GlobalIllumination.OFF);
            compareWhileOff(vanilla, time, "faux-pbr", () -> VibrancySettings.fauxPbrEnabled = true, () -> VibrancySettings.fauxPbrEnabled = false);
            compareWhileOff(vanilla, time, "raking-light", () -> VibrancySettings.rakingLightEnabled = true, () -> VibrancySettings.rakingLightEnabled = false);
            check("smooth light waits for the mod, " + time, !AmbientLight.INSTANCE.isSmooth(), "");

            context.runOnClient(client -> VibrancySettings.enabled = true);
            byte[] on = still("on-" + time);
            check("the mod shows when it is on, " + time, !Arrays.equals(vanilla, on), "");
            check("smooth light comes with the mod, " + time, AmbientLight.INSTANCE.isSmooth(), "");
            context.runOnClient(client -> VibrancySettings.enabled = false);
            check("switching the mod off brings the game's look back, " + time, Arrays.equals(vanilla, still("off-again-" + time)), "pictures differ");
            context.runOnClient(client -> VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED);

            // without lights the terrain is built exactly like in a game without the mod
            var raytraced = BlockLightType.Raytraced.registry;
            var subtle = BlockLightType.Subtle.registry;
            rebuildWith(Map.of(), Map.of());
            check("terrain looks like it would without any lights, " + time, Arrays.equals(vanilla, still("off-no-lights-" + time)), "pictures differ");
            rebuildWith(raytraced, subtle);
        }

        context.runOnClient(client -> VibrancySettings.enabled = true);
        command("tick unfreeze");
    }

    /** Smooth light and global illumination share a volume, turning one off has to leave the other as it is. */
    private void partsOfTheVolume() throws IOException {
        clear();
        steadyBlockLight = true;
        command("time set midnight");
        command("fill -8 -60 12 8 -55 12 orange_concrete");
        command("setblock 0 -60 8 glowstone");
        stand(0.5, -57.5, -1.5, 0, 22);
        command("tick freeze");
        context.runOnClient(client -> {
            client.options.vignette().set(false);
            VibrancySettings.flickerStrength = 0;
            VibrancySettings.vanillaLight = VanillaLightMode.SMOOTH;
        });
        byte[] smooth = still("volume-smooth");
        context.runOnClient(client -> VibrancySettings.globalIllumination = GlobalIllumination.ON);
        still("volume-both");
        context.runOnClient(client -> VibrancySettings.globalIllumination = GlobalIllumination.OFF);
        int withoutBounce = AmbientQa.largestDifference(smooth, still("volume-smooth-again"));
        check("smooth light stays when global illumination is turned off", withoutBounce <= 1, withoutBounce);
        context.runOnClient(client -> {
            VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED;
            VibrancySettings.globalIllumination = GlobalIllumination.ON;
        });
        byte[] bounced = still("volume-bounce");
        context.runOnClient(client -> VibrancySettings.vanillaLight = VanillaLightMode.SMOOTH);
        still("volume-both-again");
        context.runOnClient(client -> VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED);
        int withoutSmooth = AmbientQa.largestDifference(bounced, still("volume-bounce-again"));
        check("bounced light stays when smooth light is turned off", withoutSmooth <= 1, withoutSmooth);
        command("tick unfreeze");
    }

    private int skyUpdates() {
        return context.computeOnClient(client -> ((SkyShadowMapProvider) SkyLight.INSTANCE.getShadows()).getUpdates());
    }

    private void frozenTime() {
        clear();
        command("time set 3000");
        stand(0.5, -57.5, -1.5, 0, 22);
        command("tick freeze");
        // the first change is drawn whenever the last one was in an earlier tick
        command("fill 3 -60 6 3 -57 6 stone");
        context.waitTicks(40);
        int before = skyUpdates();
        command("fill 0 -60 6 0 -57 6 stone");
        context.waitTicks(40);
        picture("frozen-time");
        check("sky shadows follow blocks while the game's time stands still", skyUpdates() > before, skyUpdates() - before);
        command("tick unfreeze");
    }

    /** Nothing may hold on to a level that was left, or to its textures. */
    private void leaveLevel() {
        command("setblock 0 -60 8 torch");
        command("setblock 2 -60 8 magma_block");
        context.waitTicks(40);
        var level = new WeakReference<>(context.computeOnClient(client -> client.level));
        game.close();
        context.waitTicks(20);
        check("the light volume ends with the level", AmbientLight.INSTANCE.describe().equals("off"), AmbientLight.INSTANCE.describe());
        // the empty one and the one for missing materials
        check("shadow maps end with the level", ShadowMap.Companion.getCount() <= 2, ShadowMap.Companion.getCount());
        check("no subtle lights are left", SubtleLightStorage.sections.isEmpty(), SubtleLightStorage.sections.size());

        for (int i = 0; i < 20 && level.get() != null; i++) {
            System.gc();
            context.waitTicks(5);
        }

        checks.put("the level was freed", level.get() == null);

        game = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(settings -> settings.setSeed("26")).create();
        game.getConnection().waitForChunksRender();
        command("gamemode spectator @a");
        command("time set midnight");
        command("setblock 0 -60 6 torch");
        command("setblock 1 -60 7 stone");
        stand(0.5, -57.5, 0.5, 0, 25);
        context.waitTicks(20);
        picture("next-level");
        check("lights work in the next level", BlockLightRenderer.INSTANCE.getRendered() == 1, BlockLightRenderer.INSTANCE.getRendered());
        check("and so does the light volume", !AmbientLight.INSTANCE.describe().equals("off"), AmbientLight.INSTANCE.describe());
    }

    private void rebuildWith(Map<BlockState, BlockLightType.Raytraced.Info> raytraced, Map<BlockState, BlockLightType.Subtle.Info> subtle) {
        context.runOnClient(client -> {
            BlockLightType.Raytraced.registry = raytraced;
            BlockLightType.Subtle.registry = subtle;
            client.levelExtractor.allChanged();
        });
    }

    private void compareWhileOff(byte[] vanilla, String time, String name, Runnable set, Runnable reset) {
        context.runOnClient(client -> set.run());
        byte[] changed = still("off-" + time + "-" + name);
        context.runOnClient(client -> reset.run());
        check("no effect while the mod is off: " + name + ", " + time, Arrays.equals(vanilla, changed), "pictures differ");
    }

    /** A picture once all terrain is built. */
    private byte[] still(String name) {
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
        context.waitTicks(40);

        try {
            return Files.readAllBytes(picture(name));
        } catch (IOException problem) {
            throw new java.io.UncheckedIOException(problem);
        }
    }

    /** Many models near many lights, standing still, for comparing the pictures of two builds. */
    private void mobs() {
        String[] mobs = {"cow", "sheep", "villager", "iron_golem", "slime", "armor_stand", "chicken", "pig"};
        steadyBlockLight = true;
        context.runOnClient(client -> client.options.vignette().set(false));
        clear();

        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 8; column++) {
                command("summon %s %d -60 %d {NoAI:1b,NoGravity:1b,Size:1,Color:0b,Rotation:[%df,0f],equipment:{chest:{id:\"iron_chestplate\"},head:{id:\"diamond_helmet\"}}}"
                        .formatted(mobs[(row * 3 + column) % mobs.length], column * 3 - 10, row * 3 + 4, 60 * column));
            }
        }

        for (int x = -10; x <= 10; x += 5) {
            command("setblock %d -60 2 torch".formatted(x));
            command("setblock %d -60 8 torch".formatted(x + 1));
            command("setblock %d -60 17 chest".formatted(x));
        }

        stand(0.5, -56, -3.5, 0, 28);
        command("tick freeze");
        context.waitTicks(5);
        context.runOnClient(client -> {
            client.particleEngine.clearParticles();
            VibrancySettings.flickerStrength = 0;
        });

        for (String time : List.of("midnight", "3000", "11000")) {
            command("time set " + time);
            context.waitTicks(20);
            both("mobs-" + time);
        }

        improvedTransparency(true);
        both("mobs-improved");
        improvedTransparency(false);
        command("tick unfreeze");
    }

    /** An entity of another mod that can't be drawn a second time must not take the game or its neighbours along. */
    private void offenders() {
        context.runOnClient(client -> BrokenRenderer.replaceThatOf(EntityTypes.PIG));
        clear();
        command("time set midnight");
        command("fill -8 -60 12 8 -55 12 white_concrete");
        command("setblock 0 -60 5 torch");
        command("summon cow -1.5 -60 7.5 {NoAI:1b,Rotation:[90f,0f]}");
        stand(0.5, -57.5, -1.5, 0, 22);
        check("the cow has a shadow", EntityShadowMaps.INSTANCE.getCount() == 1, EntityShadowMaps.INSTANCE.getCount());
        command("summon pig 1.5 -60 7.5 {NoAI:1b,Rotation:[90f,0f]}");
        context.waitTicks(40);
        check("the pig is only tried once", BrokenRenderer.failures == 1, BrokenRenderer.failures);
        check("the cow still has a shadow", EntityShadowMaps.INSTANCE.getCount() == 1, EntityShadowMaps.INSTANCE.getCount());
        both("offenders");
        context.runOnClient(client -> client.reloadResourcePacks());
        context.waitTicks(100);
        // the reload also brought the pig's own renderer back
        context.runOnClient(client -> BrokenRenderer.replaceThatOf(EntityTypes.PIG));
        context.waitTicks(10);
        check("a reload gives it another chance", BrokenRenderer.failures == 2, BrokenRenderer.failures);
    }

    /** More lights with entity shadows than the shared texture first has room for, up to the most that the setting allows. */
    private void crowd() {
        steadyBlockLight = true;
        clear();
        command("time set midnight");

        for (int x = -18; x <= 18; x += 4) {
            for (int z = 0; z <= 36; z += 4) {
                command("setblock %d -60 %d torch".formatted(x, z));
                command("summon armor_stand %f -60 %f {NoGravity:1b,ShowArms:1b,equipment:{chest:{id:\"iron_chestplate\"}}}".formatted(x + 1.5, z + 1.5));
            }
        }

        context.runOnClient(client -> {
            VibrancySettings.flickerStrength = 0;
            VibrancySettings.maxRaytracedLights = 1000;
            VibrancySettings.entityShadowDistance = 128;
        });
        stand(0.5, -48, -8, 0, 40);

        for (int most : new int[] {24, 64, 65, 100}) {
            context.runOnClient(client -> VibrancySettings.maxEntityShadowLights = most);
            context.waitTicks(20);
            int count = EntityShadowMaps.INSTANCE.getCount();
            check("entity shadows from %d lights".formatted(most), count == most, count);
            both("crowd-" + most);
        }
    }

    /** One view of generated land with all that changes how terrain is drawn, for runs with other mods that do so too. */
    private void beside() {
        command("time set 3000");
        // players start at a random place near this one
        BlockPos start = game.getServer().computeOnServer(server -> server.getRespawnData().pos());
        command("execute positioned %d 0 %d positioned over motion_blocking run tp @a ~ ~10 ~ 30 18".formatted(start.getX(), start.getZ()));
        context.waitTicks(40);
        game.getConnection().waitForChunksRender();

        for (int torch = 0; torch < 12; torch++) {
            command("execute at @a positioned ~%d ~ ~%d positioned over motion_blocking_no_leaves run setblock ~ ~ ~ torch keep"
                    .formatted(torch % 4 * 7 - 16, torch / 4 * 9 + 6));
        }

        for (String time : List.of("3000", "11500", "midnight")) {
            command("time set " + time);
            context.waitTicks(40);
            context.runOnClient(client -> VibrancySettings.enabled = false);
            still(time + "-off");
            context.runOnClient(client -> VibrancySettings.enabled = true);
            still(time + "-defaults");
            context.runOnClient(client -> VibrancySettings.vanillaLight = VanillaLightMode.SMOOTH);
            waitForAmbientLight();
            still(time + "-smooth");
            context.runOnClient(client -> VibrancySettings.globalIllumination = GlobalIllumination.ON);
            waitForAmbientLight();
            still(time + "-both");
            checks.put("light volume, " + time, AmbientLight.INSTANCE.describe());
            context.runOnClient(client -> VibrancySettings.vanillaLight = VanillaLightMode.UNCHANGED);
            waitForAmbientLight();
            still(time + "-bounce");
            context.runOnClient(client -> VibrancySettings.globalIllumination = GlobalIllumination.OFF);
        }

        openConfigScreen();
        picture("config");
        context.getInput().setCursorPos(context.computeOnClient(client -> client.getWindow().getScreenWidth() / 2.0), 315);
        context.waitTicks(20);
        picture("config-tooltip");
        context.clickScreenButton("gui.done");
        check("lights are drawn", BlockLightRenderer.INSTANCE.getRendered() > 0, BlockLightRenderer.INSTANCE.getRendered());
    }

    private void waitForAmbientLight() {
        for (int i = 0; i < 40 && !context.computeOnClient(client -> AmbientLight.INSTANCE.isSettled()); i++) {
            context.waitTicks(10);
        }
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

    private void both(String name) {
        context.waitTicks(10);
        picture(name);
        // the normal strength is subtle next to the game's own light, this shows the shape of shadows
        context.runOnClient(client -> VibrancySettings.raytracedLightBrightness = 4);
        context.waitTicks(2);
        picture(name + "-strong");
        context.runOnClient(client -> VibrancySettings.raytracedLightBrightness = 1);
        context.runOnClient(client -> VibrancySettings.enabled = false);
        context.waitTicks(2);
        picture(name + "-off");
        context.runOnClient(client -> VibrancySettings.enabled = true);
        context.waitTicks(4);
    }

    private void command(String command) {
        game.getServer().runCommand(command);
    }

    private void stand(double x, double y, double z, float yaw, float pitch) {
        command("tp @a %s %s %s %s %s".formatted(x, y, z, yaw, pitch));
        context.waitTicks(10);
        game.getConnection().waitForChunksRender();
    }

    private Path picture(String name) {
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(true));
        return context.takeScreenshot(name);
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
