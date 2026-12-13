package com.plasma;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Contorno de color: Plasma = rojo, Terrak = café. Se calcula en el servidor y se sincroniza a todos. */
public class Outline {
    public static final int NONE = 0, PLASMA = 1, TERRAK = 2;
    public static final int RED = 0xFF0000;
    public static final int BROWN = 0x8B4513;

    private static final Map<UUID, Integer> SENT = new HashMap<>();

    public static void init() {
        PayloadTypeRegistry.playS2C().register(OutlinePayload.ID, OutlinePayload.CODEC);

        // al entrar, el jugador recibe el contorno de todos los que ya son Plasma/Terrak
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            for (Map.Entry<UUID, Integer> en : SENT.entrySet()) {
                if (en.getValue() != NONE) sender.sendPacket(new OutlinePayload(en.getKey(), en.getValue()));
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.getPlayer().getUuid();
            if (SENT.remove(id) != null) {
                for (ServerPlayerEntity o : server.getPlayerManager().getPlayerList()) {
                    ServerPlayNetworking.send(o, new OutlinePayload(id, NONE));
                }
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTicks() % 5 != 0) return;
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                int kind = Terrak.isTerrak(p) ? TERRAK : (PlasmaMod.isPlasma(p) ? PLASMA : NONE);
                int old = SENT.getOrDefault(p.getUuid(), NONE);
                if (kind == old) continue;
                if (kind == NONE) SENT.remove(p.getUuid()); else SENT.put(p.getUuid(), kind);
                OutlinePayload payload = new OutlinePayload(p.getUuid(), kind);
                for (ServerPlayerEntity o : server.getPlayerManager().getPlayerList()) {
                    ServerPlayNetworking.send(o, payload);
                }
            }
        });
    }
}
