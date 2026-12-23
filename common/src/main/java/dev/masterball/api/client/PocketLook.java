package dev.masterball.api.client;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.Rarity;
import dev.masterball.api.item.CardItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * API 1.2.0 (2.2.0): the visual language that tells TCG Pocket cards and packs apart from the official printed TCG.
 * <ul>
 *   <li>Official TCG: the printed card (yellow border), the crimped pack, a gold "TCG" pill on zoom screens;</li>
 *   <li>TCG Pocket: a digital card (no printed border: a thin silver-cyan rim, rounder corners, a faint animated sheen on
 *       every card, the diamond / star row on generated faces), a taller sealed-end pack (PocketPackArt) and a cyan
 *       "POCKET" pill.</li>
 * </ul>
 * The item renderer ({@link CardItemRenderer}), the tooltips (CardItem / PackItem) and add-on screens use these helpers so
 * the look stays the same everywhere. Client side.
 */
public final class PocketLook {
    public static final int POCKET_ACCENT = 0xFF7FD8FF;   // cyan-ice (digital)
    public static final int POCKET_ACCENT_2 = 0xFFB98CFF; // violet
    public static final int OFFICIAL_ACCENT = 0xFFE8B730; // print gold
    /** 2.2.0: the Pocket card rim (silver-cyan). */
    public static final int POCKET_RIM = 0xFFCFF4FF;

    public static final ResourceLocation SHEEN = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/pocket_sheen.png");
    public static final ResourceLocation MARKS = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/pocket_marks.png");
    public static final ResourceLocation PILL = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/pocket_pill.png");
    /** 2.2.0: cells of {@link #MARKS} (16 px each, 80 px wide). */
    public static final int MARK_WHITE = 0, MARK_DIAMOND = 1, MARK_STAR = 2, MARK_CROWN = 3, MARK_SHINY = 4, MARK_CELLS = 5;

    private static final Map<String, Boolean> POCKET_SET = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, String> TEX_SET = new ConcurrentHashMap<>();

    private PocketLook() {}

    /** CardCatalog.set(id).pocket(); unknown sets are false. Memoized. */
    public static boolean isPocketSet(@Nullable String setId) {
        if (setId == null || setId.isEmpty()) return false;
        return POCKET_SET.computeIfAbsent(setId, s -> {
            CardCatalog.SetInfo info = CardCatalog.set(s);
            return info != null && info.pocket();
        });
    }

    public static boolean isPocketCard(@Nullable ResourceLocation cardId) {
        return cardId != null && isPocketSet(CardInfo.setId(cardId));
    }

    /**
     * 2.2.0: the set of a card or pack texture id (masterball:textures/cards/&lt;set&gt;/... or textures/packs/&lt;set&gt;/...),
     * or "" for anything else. Lets screens that only hold a texture (zoom, duel) pick the Pocket frame.
     */
    public static String setOfTexture(@Nullable ResourceLocation tex) {
        if (tex == null || !CardInfo.NS.equals(tex.getNamespace())) return "";
        return TEX_SET.computeIfAbsent(tex, t -> {
            String p = t.getPath();
            String prefix = p.startsWith("textures/cards/") ? "textures/cards/" : p.startsWith("textures/packs/") ? "textures/packs/" : null;
            if (prefix == null) return "";
            int slash = p.indexOf('/', prefix.length());
            return slash > prefix.length() ? p.substring(prefix.length(), slash) : "";
        });
    }

    /** 2.2.0: is this card / pack texture from a TCG Pocket set? */
    public static boolean isPocketTexture(@Nullable ResourceLocation tex) {
        return isPocketSet(setOfTexture(tex));
    }

    /** 2.2.0: the Pocket rarity symbols as text ("◆◆◆", "★★", "✵", "♛"); "" for official rarities. */
    public static String raritySymbols(Rarity r) {
        return CardItem.pocketSymbols(r);
    }

    /** 2.2.0: which {@link #MARKS} cell draws this rarity's symbol, or -1 (not a Pocket rarity). */
    public static int markCell(Rarity r) {
        if (r == null || !r.isPocket()) return -1;
        if (r.key.startsWith("pocket_diamond")) return MARK_DIAMOND;
        if (r.key.startsWith("pocket_star")) return MARK_STAR;
        if (r.key.startsWith("pocket_shiny")) return MARK_SHINY;
        if (r.key.equals("pocket_crown")) return MARK_CROWN;
        return -1;
    }

    /** 2.2.0: how many symbols the rarity shows (1..4), 0 for official rarities. */
    public static int markCount(Rarity r) {
        return CardItem.pocketSymbolCount(r);
    }

    /**
     * Small "POCKET" / "TCG" pill at (x, y) in GUI space (top-left corner). Returns {w, h}. Pocket: cyan to violet with
     * dark text; official: print gold with dark text.
     */
    public static int[] drawFormatPill(GuiGraphics g, int x, int y, boolean pocket) {
        Font font = Minecraft.getInstance().font;
        Component label = Component.translatable(pocket ? "masterball.pocket.pill.pocket" : "masterball.pocket.pill.official");
        int tw = font.width(label), w = tw + 8, h = 11;
        int a = pocket ? POCKET_ACCENT : OFFICIAL_ACCENT, b = pocket ? POCKET_ACCENT_2 : 0xFFC98F1C;
        int edge = pocket ? 0xFF2A3E66 : 0xFF5A3A06;
        // rounded pill: 1 px cut corners, horizontal gradient in 4 steps, gloss on the top row
        g.fill(x + 1, y, x + w - 1, y + h, edge);
        g.fill(x, y + 1, x + w, y + h - 1, edge);
        for (int i = 0; i < 4; i++) {
            int x0 = x + 1 + (w - 2) * i / 4, x1 = x + 1 + (w - 2) * (i + 1) / 4;
            g.fill(x0, y + 1, x1, y + h - 1, mix(a, b, i / 3f));
        }
        g.fill(x + 2, y + 1, x + w - 2, y + 3, 0x55FFFFFF);
        g.drawString(font, label, x + 4, y + 2, pocket ? 0xFF0B1630 : 0xFF2A1A02, false);
        return new int[]{w, h};
    }

    /** 2.2.0: ARGB mix. */
    public static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        int aa = a >>> 24, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = b >>> 24, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }

    /** Pack texture -> {generated 0/1, checked at ms}. */
    private static final Map<ResourceLocation, long[]> GENERATED = new ConcurrentHashMap<>();

    /**
     * 2.2.0: is this pack texture (masterball:textures/packs/&lt;set&gt;/...) the generated Pocket wrapper (PocketPackArt)
     * rather than a downloaded photo? Only then do renderers lay the light sweep over its slimmer body. Re-checked every 5 s
     * (a photo may arrive). Any thread.
     */
    public static boolean isGeneratedPocketTexture(@Nullable ResourceLocation packTex) {
        if (packTex == null) return false;
        long now = System.currentTimeMillis();
        long[] e = GENERATED.get(packTex);
        if (e != null && now - e[1] < 5000L) return e[0] != 0;
        String path = packTex.getPath();
        boolean gen = CardInfo.NS.equals(packTex.getNamespace()) && path.startsWith("textures/packs/")
                && dev.masterball.api.client.images.ImageResourcePack.generatedKind(path.substring("textures/packs/".length()))
                == dev.masterball.api.client.images.ImageResourcePack.GEN_POCKET;
        if (GENERATED.size() > 4096) GENERATED.clear();
        GENERATED.put(packTex, new long[]{gen ? 1 : 0, now});
        return gen;
    }

    /** 2.2.0: 0..1 phase of the Pocket sheen for this id (animated; each card a little out of step). */
    public static float sheenPhase(@Nullable ResourceLocation id) {
        long period = 4200L;
        int offset = id == null ? 0 : Math.floorMod(id.hashCode(), (int) period);
        return ((System.currentTimeMillis() + offset) % period) / (float) period;
    }
}
