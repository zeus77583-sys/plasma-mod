package com.plasma;

public enum Ability {
    HORN("plasma_horn", "Cuerno de cabra", 200),
    SPYGLASS("plasma_spyglass", "Catalejo", 100),
    ROD("plasma_rod", "Caña de pescar", 600),
    ELYTRA("plasma_elytra", "Elytra", 300),
    BELL("plasma_bell", "Campana", 400);

    public final String id;
    public final String label;
    public final int cooldown; // en ticks (20 = 1 segundo)

    Ability(String id, String label, int cooldown) {
        this.id = id;
        this.label = label;
        this.cooldown = cooldown;
    }
}
