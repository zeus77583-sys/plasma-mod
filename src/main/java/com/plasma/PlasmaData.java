package com.plasma;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

public record PlasmaData(boolean active, int lives) {
    public static final int MAX_LIVES = 3;
    public static final PlasmaData DEFAULT = new PlasmaData(false, MAX_LIVES);

    public static final Codec<PlasmaData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.fieldOf("active").forGetter(PlasmaData::active),
            Codec.INT.fieldOf("lives").forGetter(PlasmaData::lives)
    ).apply(i, PlasmaData::new));
}
