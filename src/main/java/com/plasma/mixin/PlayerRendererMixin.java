package com.plasma.mixin;

import com.plasma.PlasmaClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerEntityRenderer.class)
public class PlayerRendererMixin {
    private static boolean plasma$logged = false;

    // Jugador aplanado: más ancho y casi sin altura
    @Inject(method = "scale(Lnet/minecraft/client/network/AbstractClientPlayerEntity;Lnet/minecraft/client/util/math/MatrixStack;F)V",
            at = @At("TAIL"), require = 0)
    private void plasma$flatten(AbstractClientPlayerEntity player, MatrixStack matrices, float amount, CallbackInfo ci) {
        if (PlasmaClient.isFlat(player.getId())) {
            matrices.scale(1.4f, 0.1f, 1.4f);
            if (!plasma$logged) {
                plasma$logged = true;
                com.plasma.PlasmaMod.LOGGER.info("[Plasma] mixin de aplastado activo");
            }
        }
    }
}
