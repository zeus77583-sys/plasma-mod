package com.plasma;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry;
import net.minecraft.client.particle.CloudParticle;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;

public class PlasmaClient implements ClientModInitializer {
    private static KeyBinding dashKey;
    private static final Set<Integer> FLAT = new HashSet<>();

    public static boolean isFlat(int entityId) { return FLAT.contains(entityId); }

    // contorno: UUID -> Outline.PLASMA / Outline.TERRAK
    private static final java.util.Map<java.util.UUID, Integer> OUTLINE = new java.util.HashMap<>();

    /** Color del contorno (RGB) del jugador, o -1 si no tiene. */
    public static int outlineColor(java.util.UUID id) {
        Integer k = OUTLINE.get(id);
        if (k == null) return -1;
        return k == Outline.TERRAK ? Outline.BROWN : (k == Outline.PLASMA ? Outline.RED : -1);
    }
    private boolean jumpWasDown = false;
    private int airTicks = 0;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(FlatPayload.ID, (payload, ctx) -> {
            if (payload.flat()) FLAT.add(payload.entityId());
            else FLAT.remove(payload.entityId());
        });
        ClientPlayNetworking.registerGlobalReceiver(OutlinePayload.ID, (payload, ctx) -> {
            if (payload.kind() == Outline.NONE) OUTLINE.remove(payload.player());
            else OUTLINE.put(payload.player(), payload.kind());
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { FLAT.clear(); OUTLINE.clear(); });

        ParticleFactoryRegistry.getInstance().register(PlasmaMod.DUST, CloudParticle.CloudFactory::new);
        ParticleFactoryRegistry.getInstance().register(Terrak.DUST_SMALL, CloudParticle.CloudFactory::new);
        ParticleFactoryRegistry.getInstance().register(Terrak.DUST_MEDIUM, CloudParticle.CloudFactory::new);
        ParticleFactoryRegistry.getInstance().register(Terrak.BREATH, CloudParticle.CloudFactory::new);
        ParticleFactoryRegistry.getInstance().register(Terrak.STUNNED, CloudParticle.CloudFactory::new);

        dashKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.plasma.dash", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_R, "category.plasma"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var p = client.player;
            if (p == null) return;

            boolean jump = client.options.jumpKey.isPressed();
            airTicks = p.isOnGround() ? 0 : airTicks + 1;

            // segundo salto en el aire (nueva pulsación)
            if (jump && !jumpWasDown && airTicks > 2 && !p.getAbilities().flying
                    && !p.isClimbing() && !p.isTouchingWater()) {
                ClientPlayNetworking.send(new PlasmaPayload(0, 0, 0));
            }
            jumpWasDown = jump;

            // dash según la dirección en que te mueves (W/A/S/D)
            while (dashKey.wasPressed()) {
                int f = (client.options.forwardKey.isPressed() ? 1 : 0) - (client.options.backKey.isPressed() ? 1 : 0);
                int s = (client.options.rightKey.isPressed() ? 1 : 0) - (client.options.leftKey.isPressed() ? 1 : 0);
                ClientPlayNetworking.send(new PlasmaPayload(1, f, s));
            }
        });
    }
}
