package dev.masterball.api.card;

import net.minecraft.network.chat.Component;

/**
 * Foil patterns. The era ones are carried by each Holo Rare according to its set (RarityData); the special ones belong to
 * specific products or events; the reverse holo ones come from the card's {@link PrintVariant}.
 */
public enum FoilPattern {
    // holo by era
    STARLIGHT("starlight"), COSMOS("cosmos"), TINSEL("tinsel"), SHEEN("sheen"), WATER_WEB("water_web"), LINE("line"), MIRAGE("mirage"),
    // product or event specials
    CRACKED_ICE("cracked_ice"), CROSSHATCH("crosshatch"), SEQUIN("sequin"), CONFETTI("confetti"),
    // reverse holo
    REVERSE_STANDARD("reverse_standard"), FIREWORKS("fireworks"), EXPANSION_STAMP("expansion_stamp"),
    POKE_BALL("poke_ball"), MASTER_BALL("master_ball"), LOVE_BALL("love_ball"), FRIEND_BALL("friend_ball"),
    QUICK_BALL("quick_ball"), DUSK_BALL("dusk_ball");

    public final String key;

    FoilPattern(String key) { this.key = key; }

    public Component displayName() { return Component.translatable("masterball.foil." + key); }

    public Component description() { return Component.translatable("masterball.foil.desc." + key); }

    public static FoilPattern byKey(String key) {
        for (FoilPattern f : values()) if (f.key.equals(key)) return f;
        return null;
    }
}
