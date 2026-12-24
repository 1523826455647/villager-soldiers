package com.teo.villagersoldiers;

public enum SoldierClass {
    SOLDIER("soldier", 30.0, 6.0, 0.30, 3.0, 0.7),
    ARCHER("archer", 20.0, 3.0, 0.32, 2.0, 0.5),
    CAVALRY("cavalry", 35.0, 6.0, 0.30, 3.0, 0.7),
    HEALER("healer", 22.0, 2.0, 0.31, 2.0, 0.2),
    ELITE("elite", 40.0, 7.0, 0.32, 3.0, 0.7),
    PATROL("patrol", 24.0, 6.0, 0.36, 2.5, 0.6),
    KNIGHT("knight", 60.0, 9.0, 0.32, 4.0, 0.8),
    AMMO_RUNNER("ammo_runner", 20.0, 2.0, 0.34, 2.0, 0.2),
    CROSSBOWMAN("crossbowman", 22.0, 3.0, 0.31, 2.0, 0.6),
    // Priest (v3.0.0): HP 24, magic book, AoE heal + Goddess triple spear.
    // Heal (2 HP / 4s) and spear damage (2.5, undead 10; 12 ticks apart, armor applies) are fixed by spec and
    // do not scale with level; only max health grows (+2/level).
    PRIEST("priest", 24.0, 2.0, 0.24, 2.0, 0.5),
    CRAFTSMAN("craftsman", 22.0, 2.0, 0.32, 2.0, 0.2),
    MINER("miner", 22.0, 2.0, 0.32, 2.0, 0.2),
    FARMER("farmer", 22.0, 2.0, 0.32, 2.0, 0.2);

    public final String id;
    public final double baseHealth;
    public final double baseAttack;
    public final double speed;
    public final double healthPerLevel;
    public final double powerPerLevel;

    SoldierClass(String id, double hp, double atk, double speed, double hpLvl, double powLvl) {
        this.id = id; this.baseHealth = hp; this.baseAttack = atk; this.speed = speed;
        this.healthPerLevel = hpLvl; this.powerPerLevel = powLvl;
    }
    public static SoldierClass byName(String n) {
        for (SoldierClass c : values()) if (c.id.equals(n)) return c;
        return SOLDIER;
    }
}
