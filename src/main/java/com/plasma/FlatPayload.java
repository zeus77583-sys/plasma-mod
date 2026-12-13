package com.plasma;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Servidor -> clientes: este jugador está aplanado (true) o ya no (false). */
public record FlatPayload(int entityId, boolean flat) implements CustomPayload {
    public static final CustomPayload.Id<FlatPayload> ID =
            new CustomPayload.Id<>(Identifier.of("plasma", "flat"));
    public static final PacketCodec<RegistryByteBuf, FlatPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.INTEGER, FlatPayload::entityId,
            PacketCodecs.BOOL, FlatPayload::flat,
            FlatPayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() { return ID; }
}
