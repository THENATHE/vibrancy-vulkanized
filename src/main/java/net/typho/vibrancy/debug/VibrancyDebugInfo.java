package net.typho.vibrancy.debug;

import com.thenathe.vibrancyvulkanized.ambient.AmbientLight;
import com.thenathe.vibrancyvulkanized.render.BlockLightRenderer;
import com.thenathe.vibrancyvulkanized.render.DrawMode;
import com.thenathe.vibrancyvulkanized.render.EntityGeometry;
import com.thenathe.vibrancyvulkanized.render.EntityShadowMaps;
import com.thenathe.vibrancyvulkanized.render.SkyShadowMapProvider;
import com.thenathe.vibrancyvulkanized.render.SubtleLightAtlas;
import com.thenathe.vibrancyvulkanized.rt.RayTracing;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.debug.DebugGroup;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.typho.vibrancy.SkyLight;
import net.typho.vibrancy.Vibrancy;
import net.typho.vibrancy.storage.RaytracedLight;
import net.typho.vibrancy.storage.SubtleLightSection;
import net.typho.vibrancy.storage.SubtleLightStorage;
import net.typho.vibrancy.util.ShadowMap;
import org.jspecify.annotations.Nullable;

public final class VibrancyDebugInfo implements DebugScreenEntry {
    public static final VibrancyDebugInfo INSTANCE = new VibrancyDebugInfo();

    public static final NumberFormat numberFormat = NumberFormat.getInstance();

    private static final DebugGroup group = DebugGroup.Builder.titled("Vibrancy").build();

    static {
        numberFormat.setMaximumFractionDigits(2);
    }

    private VibrancyDebugInfo() {
    }

    @Override
    public void display(
            DebugScreenDisplayer displayer,
            @Nullable Level serverOrClientLevel,
            @Nullable LevelChunk clientChunk,
            @Nullable LevelChunk serverChunk
    ) {
        var lights = new ArrayList<RaytracedLight>();
        Vibrancy.allBlockLightStorages().forEach(storage -> lights.addAll(storage.raytracedLights.values()));
        var subtleSections = SubtleLightStorage.sections.values();
        long traced = BlockLightRenderer.INSTANCE.getVisible().stream().filter(BlockLightRenderer.INSTANCE::isTraced).count();

        displayer.addToGroup(group, "- Sections changed: " + Vibrancy.getSectionsChangedLastFrame());
        displayer.addToGroup(group, "- Draw calls: " + Vibrancy.drawCallsThisFrame + " (" + DrawMode.getCurrent().name().toLowerCase(Locale.ROOT) + ")");

        displayer.addToGroup(group, ChatFormatting.UNDERLINE + "Raytraced Lights");
        displayer.addToGroup(group, "- Collected (this frame): " + BlockLightRenderer.INSTANCE.getCollected()
                + " (avg. " + average(lights.stream().mapToInt(light -> light.numCollects)) + ")");
        displayer.addToGroup(group, "- Updated (this frame): " + BlockLightRenderer.INSTANCE.getShadowMaps().getUpdatedMaps()
                + " (avg. " + average(lights.stream().mapToInt(light -> light.numUpdates)) + ")");
        displayer.addToGroup(group, "- Entity shadows: " + EntityShadowMaps.INSTANCE.getCount() + " light(s), " + EntityGeometry.INSTANCE.getLastEntryCount() + " model(s)");
        displayer.addToGroup(group, "- Ray tracing: " + traced + " on screen, " + RayTracing.describe());
        displayer.addToGroup(group, "- Rendered: " + BlockLightRenderer.INSTANCE.getRendered() + "/" + BlockLightRenderer.INSTANCE.getTotal());

        displayer.addToGroup(group, ChatFormatting.UNDERLINE + "Smooth Light and Global Illumination");
        displayer.addToGroup(group, "- " + AmbientLight.INSTANCE.describe());

        displayer.addToGroup(group, ChatFormatting.UNDERLINE + "Subtle Lights");
        displayer.addToGroup(group, "- Updated (this frame): " + SubtleLightStorage.getUpdated()
                + " (avg. " + average(subtleSections.stream().mapToInt(section -> section.numUpdates)) + ")");
        displayer.addToGroup(group, "- Rendered: " + SubtleLightStorage.getRendered() + "/" + subtleSections.size()
                + " (" + SubtleLightAtlas.INSTANCE.getPageCount() + " page(s))");

        displayer.addToGroup(group, ChatFormatting.UNDERLINE + "Sky Light");

        if (!SkyLight.isRendered()) {
            displayer.addToGroup(group, "- Not rendered");
        } else if (SkyLight.getShadows() instanceof SkyShadowMapProvider maps) {
            displayer.addToGroup(group, "- Updated " + maps.getUpdates() + " times");
        }

        displayer.addToGroup(group, ChatFormatting.UNDERLINE + "Memory Usage");
        checkCount(displayer, "Block lights", RaytracedLight.getCount(), lights.size());
        checkCount(displayer, "Subtle light sections", SubtleLightSection.getCount(), subtleSections.size());
        displayer.addToGroup(group, "- Shadow maps: " + ShadowMap.getCount());
    }

    private static void checkCount(DebugScreenDisplayer displayer, String type, int actual, int expected) {
        if (actual == expected) {
            displayer.addToGroup(group, "- " + type + ": " + actual);
        } else {
            displayer.addToGroup(group, "- " + ChatFormatting.RED + ChatFormatting.BOLD + type + ": " + actual
                    + " (Expected " + expected + "! This is a problem, please report it)");
        }
    }

    private static String average(IntStream values) {
        return numberFormat.format(values.average().orElse(0));
    }

    /** The one the player looks at. */
    private static @Nullable RaytracedLight selectedLight() {
        if (Minecraft.getInstance().hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            return Vibrancy.getBlockLightAt(hit.getBlockPos());
        }

        return null;
    }

    /** Called every tick, so that presses without a selected light aren't kept for the next one. */
    public static void handleInput() {
        while (Vibrancy.debugReloadSelectedLight.consumeClick()) {
            RaytracedLight light = selectedLight();

            if (light != null) {
                light.collectDirty = true;
                BlockLightRenderer.INSTANCE.invalidate(light);
            }
        }
    }

    public static void displayExtra(GuiGraphicsExtractor graphics) {
        var minecraft = Minecraft.getInstance();

        if (minecraft.hitResult != null && minecraft.hitResult.getType() == HitResult.Type.BLOCK) {
            RaytracedLight light = selectedLight();

            if (light != null) {
                showTooltip(graphics, describe(light));
            }
        } else if (SkyLight.isRendered() && minecraft.getCameraEntity() != null) {
            var lookAngle = minecraft.getCameraEntity().getLookAngle().toVector3f();

            if (SkyLight.getLightDirection().dot(lookAngle) > 0.98f) {
                showTooltip(graphics, describeSkyLight());
            }
        }
    }

    private static List<ClientTooltipComponent> describe(RaytracedLight light) {
        var shadows = BlockLightRenderer.INSTANCE.getShadowMaps();
        ShadowMap solid = shadows.getSolidMap(light);
        ShadowMap translucent = shadows.getTranslucentMap(light);
        int sectionCount = light.getSections().values().stream().mapToInt(List::size).sum();
        var lines = new ArrayList<ClientTooltipComponent>();

        lines.add(line("Raytraced Light at x=" + light.pos.getX() + ", y=" + light.pos.getY() + ", z=" + light.pos.getZ()));
        lines.add(line(Component.literal("- Block: ").append(light.state.getBlock().getName())));
        lines.add(line("- Crosses " + light.getSections().size() + " region(s), " + sectionCount + " section(s)"));
        lines.add(line("- Collected " + light.numCollects + " times" + (light.collectDirty ? " (dirty)" : "")));
        lines.add(line("- Updated " + light.numUpdates + " times" + (solid != null && shadows.isDirty(light) ? " (dirty)" : "")));

        if (!light.getAnimatedTextures().isEmpty()) {
            lines.add(line("- " + light.getAnimatedTextures().size() + " animated texture(s)"));
        }

        if (solid != null) {
            lines.add(line("Shadow Map:"));
            lines.add(new ShadowMapTooltipComponent(solid.getDepth(), 288));
        }

        if (translucent == null) {
            lines.add(line("No translucent"));
        } else {
            lines.add(line("Has translucent"));
            lines.add(new ShadowMapTooltipComponent(translucent.getColor(), 288));
        }

        lines.add(line(Component.literal("Press ").append(Vibrancy.debugReloadSelectedLight.getTranslatedKeyMessage()).append(" to force reload this light")));
        return lines;
    }

    private static List<ClientTooltipComponent> describeSkyLight() {
        var lines = new ArrayList<ClientTooltipComponent>();
        lines.add(line("Sky Light"));
        lines.add(line("- Direction: " + SkyLight.getLightDirection().toString(numberFormat)));
        lines.add(line("- Color: " + SkyLight.getLightColor().toString(numberFormat)));

        if (SkyLight.getShadows() instanceof SkyShadowMapProvider maps && maps.getSolidMap() != null) {
            lines.add(line("Shadow Map:"));
            lines.add(new ShadowMapTooltipComponent(maps.getSolidMap().getDepth(), 256));
        }

        return lines;
    }

    private static void showTooltip(GuiGraphicsExtractor graphics, List<ClientTooltipComponent> lines) {
        graphics.tooltip(
                Minecraft.getInstance().font,
                lines,
                graphics.guiWidth() / 2,
                graphics.guiHeight() / 2,
                DefaultTooltipPositioner.INSTANCE,
                null,
                0
        );
    }

    private static ClientTooltipComponent line(String text) {
        return line(Component.literal(text));
    }

    private static ClientTooltipComponent line(Component text) {
        return ClientTooltipComponent.create(text.getVisualOrderText());
    }
}
