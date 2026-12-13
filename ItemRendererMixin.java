package com.plasma.mixin;

import com.plasma.PlasmaMod;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.ItemRenderer;
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.util.ModelIdentifier;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemRenderer.class)
public abstract class ItemRendererMixin {
    private static boolean plasma$logged = false;

    @Shadow
    public abstract void renderItem(ItemStack stack, ModelTransformationMode mode, boolean leftHanded,
                                    MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                    int light, int overlay, BakedModel model);

    // En el inventario/suelo se ve tu textura; en la mano se ve la ballesta original
    @Inject(method = "renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/render/model/json/ModelTransformationMode;ZLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;IILnet/minecraft/client/render/model/BakedModel;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void plasma$vanillaCrossbowInHand(ItemStack stack, ModelTransformationMode mode, boolean leftHanded,
                                              MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                              int light, int overlay, BakedModel model, CallbackInfo ci) {
        if (!stack.isOf(PlasmaMod.PLASMA_CROSSBOW)) return;
        boolean inHand = mode == ModelTransformationMode.FIRST_PERSON_LEFT_HAND
                || mode == ModelTransformationMode.FIRST_PERSON_RIGHT_HAND
                || mode == ModelTransformationMode.THIRD_PERSON_LEFT_HAND
                || mode == ModelTransformationMode.THIRD_PERSON_RIGHT_HAND;
        if (!inHand) return;
        BakedModel vanilla = MinecraftClient.getInstance().getBakedModelManager()
                .getModel(ModelIdentifier.ofInventoryVariant(Identifier.of("minecraft", "crossbow")));
        if (model == vanilla) return;
        if (!plasma$logged) {
            plasma$logged = true;
            PlasmaMod.LOGGER.info("[Plasma] mixin de ballesta en mano activo");
        }
        this.renderItem(stack, mode, leftHanded, matrices, vertexConsumers, light, overlay, vanilla);
        ci.cancel();
    }
}
