package net.typho.vibrancy.mixin.atlas;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.thenathe.vibrancyvulkanized.render.WaterTransmission;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.atlas.SpriteResourceLoader;
import net.minecraft.client.renderer.texture.atlas.SpriteSourceList;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.typho.vibrancy.Vibrancy;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

@Mixin(AtlasManager.class)
public class AtlasManagerMixin {
    @Shadow
    @Final
    private static Logger LOGGER;

    @SuppressWarnings("unchecked")
    @WrapOperation(
            method = "<clinit>",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;of([Ljava/lang/Object;)Ljava/util/List;"
            )
    )
    private static <E> List<E> clinit(@NotNull E[] elements, Operation<List<E>> original) {
        List<Object> atlases = new ArrayList<>(original.call((Object) elements));
        atlases.add(new AtlasManager.AtlasConfig(Vibrancy.transmissionAtlasLocation, Vibrancy.transmissionAtlasId, true));
        atlases.add(new AtlasManager.AtlasConfig(Vibrancy.materialAtlasLocation, Vibrancy.materialAtlasId, true));
        return (List<E>) atlases;
    }

    @WrapOperation(
            method = "reload",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"
            )
    )
    private void reload(
            List<AtlasManager.PendingStitch> instance,
            Consumer<AtlasManager.PendingStitch> consumer,
            Operation<Void> original,
            @Local(argsOnly = true, ordinal = 0) Executor executor,
            @Local ResourceManager resourceManager
    ) {
        original.call(instance.stream().filter(stitch -> !stitch.entry().config().definitionLocation().getNamespace().equals(Vibrancy.MOD_ID)).toList(), consumer);

        instance.stream().filter(stitch -> stitch.entry().config().definitionLocation().getNamespace().equals(Vibrancy.MOD_ID)).toList().forEach(pending -> {
            SpriteResourceLoader resourceLoader = SpriteResourceLoader.create(pending.entry().config().additionalMetadata());
            String path = pending.entry().config().definitionLocation().getPath();
            int typeSeparator = path.lastIndexOf('/');
            String type = typeSeparator < 0 ? "" : path.substring(typeSeparator + 1);
            Identifier mainAtlasId = Identifier.bySeparator(typeSeparator < 0 ? path : path.substring(0, typeSeparator), '/');
            CompletableFuture<SpriteLoader.Preparations> mainPreparations = instance.stream().filter(stitch -> stitch.entry().config().definitionLocation().equals(mainAtlasId)).findFirst().orElseThrow().preparations();

            CompletableFuture.supplyAsync(() -> SpriteSourceList.load(resourceManager, pending.entry().config().definitionLocation()).list(resourceManager), executor)
                    .thenCompose(sprites -> SpriteLoaderAccessor.vibrancy$runSpriteSuppliers(resourceLoader, sprites, executor))
                    .thenCombineAsync(mainPreparations, (sprites, mainAtlas) -> {
                        var map = new HashMap<Identifier, TextureAtlasSprite>();

                        for (SpriteContents sprite : sprites) {
                            TextureAtlasSprite mainSprite = mainAtlas.getSprite(sprite.name());

                            if (mainSprite == null) {
                                LOGGER.error("(Vibrancy) Sprite {} does not exist in atlas {}", sprite.name(), mainAtlasId);
                            } else {
                                if (type.equals("transmission") && WaterTransmission.INSTANCE.isWater(sprite.name())) {
                                    WaterTransmission.INSTANCE.soften(((SpriteContentsAccessor) sprite).vibrancy$originalImage());
                                }

                                map.put(sprite.name(), TextureAtlasSpriteAccessor.init(
                                        pending.entry().atlas().location(),
                                        Vibrancy.scaledTo(sprite, mainSprite.contents().width(), mainSprite.contents().height()),
                                        mainAtlas.width(),
                                        mainAtlas.height(),
                                        mainSprite.getX(),
                                        mainSprite.getY(),
                                        ((TextureAtlasSpriteAccessor) mainSprite).vibrancy$padding()
                                ));
                            }
                        }

                        mainAtlas.regions().forEach((id, sprite) -> {
                            if (!map.containsKey(id)) {
                                map.put(id, TextureAtlasSpriteAccessor.init(
                                        pending.entry().atlas().location(),
                                        Vibrancy.getMissingSpriteForOverlay(
                                                type,
                                                sprite,
                                                id
                                        ),
                                        mainAtlas.width(),
                                        mainAtlas.height(),
                                        sprite.getX(),
                                        sprite.getY(),
                                        ((TextureAtlasSpriteAccessor) sprite).vibrancy$padding()
                                ));
                            }
                        });

                        return new SpriteLoader.Preparations(
                                mainAtlas.width(),
                                mainAtlas.height(),
                                mainAtlas.mipLevel(),
                                map.get(MissingTextureAtlasSprite.getLocation()),
                                map,
                                CompletableFuture.runAsync(() -> map.values().forEach(s -> s.contents().increaseMipLevel(mainAtlas.mipLevel())), executor)
                        );
                    }, executor)
                    .whenComplete((value, throwable) -> {
                        if (value != null) {
                            pending.preparations().complete(value);
                        } else {
                            pending.preparations().completeExceptionally(throwable);
                        }
                    });
        });
    }

    // the overlay atlases reuse the block atlas sprite names on purpose, keep them out of the global lookup
    @ModifyExpressionValue(
            method = "updateSpriteMaps",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/resources/model/sprite/AtlasManager$PendingStitchResults;joinAndUpload()Ljava/util/Map;"
            )
    )
    private Map<SpriteId, TextureAtlasSprite> hideOverlaySprites(Map<SpriteId, TextureAtlasSprite> original) {
        original.keySet().removeIf(sprite -> sprite.atlasLocation().getNamespace().equals(Vibrancy.MOD_ID));
        return original;
    }
}
