package dev.masterball.api.card;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import org.jetbrains.annotations.Nullable;

/**
 * How to recognize MasterBall Traders API cards and packs by their id.
 *
 * <pre>
 *  card:           masterball:&lt;set&gt;/cards/&lt;leaf&gt;     e.g. masterball:baseset/cards/bs004
 *  sealed pack:    masterball:&lt;set&gt;/sealed_&lt;name&gt;
 *  opened pack:    masterball:&lt;set&gt;/riped2_&lt;name&gt;  (normal) · riped3 (demigod) · riped4 (god)
 * </pre>
 * The paths are the same ones ScalperTCG used (namespace "cobbletcg"), so converting an old id only means
 * changing the namespace ({@link #migrate}). Images: masterball:textures/cards/&lt;set&gt;/&lt;leaf&gt;.png and
 * masterball:textures/packs/&lt;set&gt;/&lt;sealed|riped&gt;_&lt;name&gt;.png (image pack, see client.images).
 */
public final class CardInfo {
    public static final String NS = "masterball";
    /** ScalperTCG namespace: ids saved with it are converted to {@link #NS}. */
    public static final String LEGACY_NS = "cobbletcg";

    private CardInfo() {}

    public static Identifier id(ItemStack stack) {
        return Registries.ITEM.getId(stack.getItem());
    }

    public static boolean isCard(ItemStack stack) {
        return !stack.isEmpty() && isCard(id(stack));
    }

    public static boolean isCard(Identifier id) {
        return NS.equals(id.getNamespace()) && id.getPath().contains("/cards/");
    }

    /** "cobbletcg:x" -> "masterball:x"; any other id is returned unchanged. */
    public static Identifier migrate(Identifier id) {
        return LEGACY_NS.equals(id.getNamespace()) ? Identifier.of(NS, id.getPath()) : id;
    }

    /** Same as {@link #migrate(Identifier)} for ids saved as text (Binder, collection, favorites...). */
    public static String migrate(String id) {
        return id != null && id.startsWith(LEGACY_NS + ":") ? NS + id.substring(LEGACY_NS.length()) : id;
    }

    /** "baseset" for masterball:baseset/cards/bs004 */
    public static String setId(Identifier id) {
        String p = id.getPath();
        int i = p.indexOf('/');
        return i < 0 ? p : p.substring(0, i);
    }

    /** "bs004" for masterball:baseset/cards/bs004 */
    public static String cardId(Identifier id) {
        String p = id.getPath();
        return p.substring(p.lastIndexOf('/') + 1);
    }

    /** Card number within the set (trailing digits of the id), or -1. */
    public static int cardNumber(Identifier id) {
        String c = cardId(id);
        int end = c.length(), start = end;
        while (start > 0 && Character.isDigit(c.charAt(start - 1))) start--;
        if (start == end) return -1;
        try { return Integer.parseInt(c.substring(start, end)); } catch (NumberFormatException e) { return -1; }
    }

    /** Card image (served by the API's image pack). */
    public static Identifier texture(Identifier id) {
        return Identifier.of(NS, "textures/cards/" + setId(id) + "/" + cardId(id) + ".png");
    }

    /** Opened pack type: 1 normal, 2 demigod, 3 god; 0 if it is a sealed pack; -1 if it is not a pack. */
    public static int packTier(ItemStack stack) {
        return stack.isEmpty() ? -1 : packTier(id(stack));
    }

    public static int packTier(Identifier id) {
        if (!NS.equals(id.getNamespace())) return -1;
        String leaf = id.getPath().substring(id.getPath().lastIndexOf('/') + 1);
        if (leaf.startsWith("sealed_")) return 0;
        if (leaf.startsWith("riped2_")) return 1;
        if (leaf.startsWith("riped3_")) return 2;
        if (leaf.startsWith("riped4_")) return 3;
        return -1;
    }

    public static boolean isPack(ItemStack stack) {
        return packTier(stack) >= 0;
    }

    /**
     * Flat image of the pack:
     * masterball:mew151/sealed_mew151 -> textures/packs/mew151/sealed_mew151.png
     * masterball:mew151/riped3_mew151 -> textures/packs/mew151/riped_mew151.png (torn version)
     */
    public static Identifier packTexture(Identifier id) {
        String[] parts = id.getPath().split("/");
        String leaf = parts[parts.length - 1].replaceAll("riped\\d+", "riped");
        return Identifier.of(NS, "textures/packs/" + parts[0] + "/" + leaf + ".png");
    }

    /** Image of the sealed pack of the same set (to draw the whole pack before cutting it). */
    public static Identifier sealedTexture(Identifier id) {
        return packTexture(Identifier.of(id.getNamespace(), id.getPath().replaceAll("riped\\d+_", "sealed_")));
    }

    /** Id of a set's sealed pack (or null if the set does not exist). */
    @Nullable
    public static Identifier sealedOf(String set) {
        CardCatalog.SetInfo s = CardCatalog.set(set);
        return s == null ? null : Identifier.of(NS, set + "/sealed_" + s.pack());
    }

    /** Id of a set's opened pack of that type (1 normal, 2 demigod, 3 god). */
    @Nullable
    public static Identifier rippedOf(String set, int tier) {
        CardCatalog.SetInfo s = CardCatalog.set(set);
        return s == null ? null : Identifier.of(NS, set + "/riped" + (tier + 1) + "_" + s.pack());
    }

    @Nullable
    public static Item item(Identifier id) {
        id = migrate(id);
        return Registries.ITEM.containsId(id) ? Registries.ITEM.get(id) : null;
    }
}
