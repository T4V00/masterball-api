package dev.masterball.api.card;

import com.mojang.serialization.Codec;
import dev.masterball.api.MasterballApi;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

/**
 * Print variant of a specific card (component masterball:print). It is not a pack rarity: it is a
 * trait of that print run (1st edition, Shadowless...) or of its foil (reverse holo and its patterns).
 * No component = standard print (Unlimited in the old sets).
 *
 * <h2>Price</h2>
 * Real TCGplayer price of that variant if it exists (RarityData, field "v"); otherwise the card's standard price ×
 * the typical real ratio for its rarity family (RarityData "ratios") or, with no data, {@link #fallbackRatio}.
 *
 * <h2>When opening packs</h2>
 * Each card can come out with a variant ({@link #roll}); only the ones that really exist for that card (have a price
 * on TCGplayer), except the Base Set 4th print, which TCGplayer does not list separately.
 */
public enum PrintVariant {
    STANDARD("standard", null, 1.0),
    REVERSE_HOLO("reverse_holo", FoilPattern.REVERSE_STANDARD, 1.5),
    FIREWORKS("fireworks", FoilPattern.FIREWORKS, 2.0),
    EXPANSION_STAMP("expansion_stamp", FoilPattern.EXPANSION_STAMP, 1.5),
    POKE_BALL("poke_ball", FoilPattern.POKE_BALL, 2.5),
    MASTER_BALL("master_ball", FoilPattern.MASTER_BALL, 30.0),
    LOVE_BALL("love_ball", FoilPattern.LOVE_BALL, 1.7),
    FRIEND_BALL("friend_ball", FoilPattern.FRIEND_BALL, 1.5),
    QUICK_BALL("quick_ball", FoilPattern.QUICK_BALL, 1.5),
    DUSK_BALL("dusk_ball", FoilPattern.DUSK_BALL, 1.8),
    FIRST_EDITION("first_edition", null, 3.0),
    SHADOWLESS("shadowless", null, 2.8),
    UNLIMITED("unlimited", null, 1.0),
    FOURTH_PRINT("fourth_print", null, 1.1),
    NO_RARITY_SYMBOL("no_rarity_symbol", null, 2.0);

    public static final DataComponentType<String> COMPONENT = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,
            ResourceLocation.fromNamespaceAndPath(MasterballApi.MOD_ID, "print"), DataComponentType.<String>builder().persistent(Codec.STRING).networkSynchronized(ByteBufCodecs.STRING_UTF8).build());

    // ------------------------------------------------------------------ per-card chances when opening a pack
    /** Standard reverse holo: 1 slot per pack in the SM/SWSH eras, 2 from Scarlet & Violet onwards. */
    public static final double REVERSE_CHANCE = 0.12, REVERSE_CHANCE_SV = 0.18;
    public static final double POKE_BALL_CHANCE = 0.10, MASTER_BALL_CHANCE = 0.01, BALL_CHANCE = 0.025;
    /** Base Set: 1st edition, Shadowless and 4th print (UK). The rest come out Unlimited. */
    public static final double BS_FIRST_EDITION = 0.02, BS_SHADOWLESS = 0.06, BS_FOURTH_PRINT = 0.06;
    /** Team Rocket and Gym Challenge: 1st edition. */
    public static final double OLD_FIRST_EDITION = 0.08;

    public final String key;
    @Nullable public final FoilPattern foil;
    public final double fallbackRatio;

    PrintVariant(String key, @Nullable FoilPattern foil, double fallbackRatio) {
        this.key = key;
        this.foil = foil;
        this.fallbackRatio = fallbackRatio;
    }

    public static void init() {} // forces registration of the component

    public Component displayName() { return Component.translatable("masterball.print." + key); }

    public Component description() { return Component.translatable("masterball.print.desc." + key); }

    @Nullable
    public static PrintVariant byKey(String key) {
        for (PrintVariant v : values()) if (v.key.equals(key)) return v;
        return null;
    }

    public static PrintVariant of(ItemStack stack) {
        String k = stack.get(COMPONENT);
        PrintVariant v = k == null ? null : byKey(k);
        return v == null ? STANDARD : v;
    }

    /** Does it have a variant other than standard? (it does not go to the General Binder, like graded ones) */
    public static boolean isSpecial(ItemStack stack) {
        return of(stack) != STANDARD;
    }

    public static ItemStack apply(ItemStack stack, PrintVariant v) {
        if (v == STANDARD) stack.remove(COMPONENT);
        else stack.set(COMPONENT, v.key);
        return stack;
    }

    /** Price ratio of this variant for that card compared to its standard print. */
    public double ratio(ResourceLocation id, double standardUsd) {
        if (this == STANDARD || this == UNLIMITED) return 1.0;
        Double real = RarityData.card(id).variantUsd().get(this);
        if (real != null && standardUsd > 0) return Math.max(this == FIRST_EDITION || this == SHADOWLESS || this == MASTER_BALL ? 1.0 : 0.5, real / standardUsd);
        Double typical = RarityData.ratio(this, Rarity.of(id).family);
        return typical != null ? typical : fallbackRatio;
    }

    /** Rolls the variant of a card just pulled from a pack. */
    public static PrintVariant roll(RandomSource r, ResourceLocation id) {
        RarityData.CardData c = RarityData.card(id);
        String set = CardInfo.setId(id);
        if (set.equals("baseset")) {
            double x = r.nextDouble();
            if (x < BS_FIRST_EDITION && c.variantUsd().containsKey(FIRST_EDITION)) return FIRST_EDITION;
            if (x < BS_FIRST_EDITION + BS_SHADOWLESS && c.variantUsd().containsKey(SHADOWLESS)) return SHADOWLESS;
            if (x < BS_FIRST_EDITION + BS_SHADOWLESS + BS_FOURTH_PRINT) return FOURTH_PRINT;
            return STANDARD;
        }
        if (c.variantUsd().containsKey(FIRST_EDITION)) return r.nextDouble() < OLD_FIRST_EDITION ? FIRST_EDITION : STANDARD;
        Rarity.Family fam = c.rarity().family;
        if (fam != Rarity.Family.COMMON && fam != Rarity.Family.RARE) return STANDARD;
        RarityData.SetData s = RarityData.set(set);
        List<PrintVariant> options = new ArrayList<>();
        List<Double> chances = new ArrayList<>();
        for (PrintVariant v : new PrintVariant[]{MASTER_BALL, POKE_BALL, LOVE_BALL, FRIEND_BALL, QUICK_BALL, DUSK_BALL, REVERSE_HOLO}) {
            if (!c.variantUsd().containsKey(v)) continue;
            options.add(v);
            chances.add(switch (v) {
                case MASTER_BALL -> MASTER_BALL_CHANCE;
                case POKE_BALL -> POKE_BALL_CHANCE;
                case REVERSE_HOLO -> s != null && s.year() >= 2023 ? REVERSE_CHANCE_SV : REVERSE_CHANCE;
                default -> BALL_CHANCE;
            });
        }
        double x = r.nextDouble();
        for (int i = 0; i < options.size(); i++) {
            x -= chances.get(i);
            if (x < 0) return options.get(i);
        }
        return STANDARD;
    }

    /** Foil shown on the card: its variant's or, if standard, the holo of its set's era. */
    @Nullable
    public static FoilPattern foilOf(ItemStack stack) {
        PrintVariant v = of(stack);
        if (v.foil != null) return v.foil;
        return CardInfo.isCard(stack) ? RarityData.holoPattern(CardInfo.id(stack)) : null;
    }

    /** Variant name as displayed (standard = "Unlimited" in the 1999-2000 sets). */
    @Nullable
    public static Component label(ItemStack stack) {
        PrintVariant v = of(stack);
        if (v != STANDARD) return v.displayName();
        if (!CardInfo.isCard(stack)) return null;
        String set = CardInfo.setId(CardInfo.id(stack));
        return set.equals("baseset") || set.equals("trocket") || set.equals("gchallange") ? UNLIMITED.displayName() : null;
    }
}
