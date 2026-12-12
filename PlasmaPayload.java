package com.plasma;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** action: 0 = doble salto, 1 = dash. forward/side en -1..1 */
public record PlasmaPayload(int action, int forward, int side) implements CustomPayload {
    public static final CustomPayload.Id<PlasmaPayload> ID =
            new CustomPayload.Id<>(Identifier.of("plasma", "ability"));
    public static final PacketCodec<RegistryByteBuf, PlasmaPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.INTEGER, PlasmaPayload::action,
            PacketCodecs.INTEGER, PlasmaPayload::forward,
            PacketCodecs.INTEGER, PlasmaPayload::side,
            PlasmaPayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() { return ID; }
}
