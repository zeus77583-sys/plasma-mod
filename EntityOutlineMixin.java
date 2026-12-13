package com.plasma.mixin;

import com.plasma.PlasmaClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Contorno rojo (Plasma) / café (Terrak): fuerza el brillo y el color en el cliente. */
@Mixin(Entity.class)
public abstract class EntityOutlineMixin {
    @Inject(method = "isGlowing", at = @At("RETURN"), cancellable = true, require = 0)
    private void plasma$glow(CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity) (Object) this;
        if (self instanceof PlayerEntity && self.getWorld().isClient
                && PlasmaClient.outlineColor(self.getUuid()) != -1) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "getTeamColorValue", at = @At("RETURN"), cancellable = true, require = 0)
    private void plasma$color(CallbackInfoReturnable<Integer> cir) {
        Entity self = (Entity) (Object) this;
        if (self instanceof PlayerEntity && self.getWorld().isClient) {
            int c = PlasmaClient.outlineColor(self.getUuid());
            if (c != -1) cir.setReturnValue(c);
        }
    }
}
