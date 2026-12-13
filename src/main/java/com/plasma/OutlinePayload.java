package com.plasma;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.Uuids;

import java.util.UUID;

/** Servidor -> clientes: contorno de este jugador. kind: 0 = ninguno, 1 = Plasma (rojo), 2 = Terrak (café). */
public record OutlinePayload(UUID player, int kind) implements CustomPayload {
    public static final CustomPayload.Id<OutlinePayload> ID =
            new CustomPayload.Id<>(Identifier.of("plasma", "outline"));
    public static final PacketCodec<RegistryByteBuf, OutlinePayload> CODEC = PacketCodec.tuple(
            Uuids.PACKET_CODEC, OutlinePayload::player,
            PacketCodecs.INTEGER, OutlinePayload::kind,
            OutlinePayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() { return ID; }
}
