package com.thenathe.vibrancyvulkanized.qa;

import com.mojang.blaze3d.vertex.PoseStack;
import com.thenathe.vibrancyvulkanized.render.EntityGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

import java.util.HashMap;
import java.util.Map;

/** Gets along with the game, but gives up in the middle of a vertex when the mod draws it again. */
final class BrokenRenderer<T extends Entity> extends EntityRenderer<T, EntityRenderState> {
    static int failures;

    private BrokenRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    /** Lasts until resources are reloaded. */
    static void replaceThatOf(EntityType<?> type) {
        Minecraft client = Minecraft.getInstance();
        EntityRenderDispatcher dispatcher = client.levelRenderer.entityRenderDispatcher();
        // only the dispatcher and the font are looked at
        var context = new EntityRendererProvider.Context(dispatcher, null, null, null, null, null, null, null, client.font, null, null);

        try {
            var field = EntityRenderDispatcher.class.getDeclaredField("renderers");
            field.setAccessible(true);
            Map<Object, Object> renderers = new HashMap<>((Map<?, ?>) field.get(dispatcher));
            renderers.put(type, new BrokenRenderer<>(context));
            field.set(dispatcher, renderers);
        } catch (ReflectiveOperationException problem) {
            throw new IllegalStateException(problem);
        }
    }

    @Override
    public EntityRenderState createRenderState() {
        return new EntityRenderState();
    }

    @Override
    public void submit(EntityRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        boolean isDrawnAgain = StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> frame.getClassName().equals(EntityGeometry.class.getName())));

        if (isDrawnAgain) {
            var texture = Identifier.withDefaultNamespace("textures/block/stone.png");
            collector.submitCustomGeometry(poseStack, RenderTypes.entitySolid(texture), (pose, vertices) -> {
                failures++;
                vertices.addVertex(0, 0, 0);
                throw new IllegalStateException("broken on purpose");
            });
        }
    }
}
