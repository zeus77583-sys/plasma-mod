package com.plasma;

public enum TerrakAbility {
    HAND("terrak_hand", "Mano subterránea", 400),
    TRANSLATE("terrak_translate", "Traslado", 200),
    POWER("terrak_power", "Potenciación", 20),
    EXCALIBUR("terrak_excalibur", "Excalibur", 1200),
    SPEED("terrak_speed", "Potencia de velocidad", 100),
    SHOCKWAVE("terrak_shockwave", "Onda de choque", 300),
    CHARGE("terrak_charge", "Embestida", 300),
    VENGEANCE("terrak_vengeance", "Venganza adaptativa", 20);

    public final String id;
    public final String label;
    public final int cooldown; // ticks (20 = 1 s)

    TerrakAbility(String id, String label, int cooldown) {
        this.id = id;
        this.label = label;
        this.cooldown = cooldown;
    }
}
