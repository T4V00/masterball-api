package dev.masterball.api.card;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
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

    public static ResourceLocation id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    public static boolean isCard(ItemStack stack) {
        return !stack.isEmpty() && isCard(id(stack));
    }

    public static boolean isCard(ResourceLocation id) {
        return NS.equals(id.getNamespace()) && id.getPath().contains("/cards/");
    }

    /** "cobbletcg:x" -> "masterball:x"; any other id is returned unchanged. */
    public static ResourceLocation migrate(ResourceLocation id) {
        return LEGACY_NS.equals(id.getNamespace()) ? ResourceLocation.fromNamespaceAndPath(NS, id.getPath()) : id;
    }

    /** Same as {@link #migrate(ResourceLocation)} for ids saved as text (Binder, collection, favorites...). */
    public static String migrate(String id) {
        return id != null && id.startsWith(LEGACY_NS + ":") ? NS + id.substring(LEGACY_NS.length()) : id;
    }

    /** "baseset" for masterball:baseset/cards/bs004 */
    public static String setId(ResourceLocation id) {
        String p = id.getPath();
        int i = p.indexOf('/');
        return i < 0 ? p : p.substring(0, i);
    }

    /** "bs004" for masterball:baseset/cards/bs004 */
    public static String cardId(ResourceLocation id) {
        String p = id.getPath();
        return p.substring(p.lastIndexOf('/') + 1);
    }

    /** Card number within the set (trailing digits of the id), or -1. */
    public static int cardNumber(ResourceLocation id) {
        String c = cardId(id);
        int end = c.length(), start = end;
        while (start > 0 && Character.isDigit(c.charAt(start - 1))) start--;
        if (start == end) return -1;
        try { return Integer.parseInt(c.substring(start, end)); } catch (NumberFormatException e) { return -1; }
    }

    /** Card image (served by the API's image pack). */
    public static ResourceLocation texture(ResourceLocation id) {
        return ResourceLocation.fromNamespaceAndPath(NS, "textures/cards/" + setId(id) + "/" + cardId(id) + ".png");
    }

    /** Opened pack type: 1 normal, 2 demigod, 3 god; 0 if it is a sealed pack; -1 if it is not a pack. */
    public static int packTier(ItemStack stack) {
        return stack.isEmpty() ? -1 : packTier(id(stack));
    }

    public static int packTier(ResourceLocation id) {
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
    public static ResourceLocation packTexture(ResourceLocation id) {
        String[] parts = id.getPath().split("/");
        String leaf = parts[parts.length - 1].replaceAll("riped\\d+", "riped");
        return ResourceLocation.fromNamespaceAndPath(NS, "textures/packs/" + parts[0] + "/" + leaf + ".png");
    }

    /** Image of the sealed pack of the same set (to draw the whole pack before cutting it). */
    public static ResourceLocation sealedTexture(ResourceLocation id) {
        return packTexture(ResourceLocation.fromNamespaceAndPath(id.getNamespace(), id.getPath().replaceAll("riped\\d+_", "sealed_")));
    }

    /** Id of a set's sealed pack (or null if the set does not exist). */
    @Nullable
    public static ResourceLocation sealedOf(String set) {
        CardCatalog.SetInfo s = CardCatalog.set(set);
        return s == null ? null : ResourceLocation.fromNamespaceAndPath(NS, set + "/sealed_" + s.pack());
    }

    /** Id of a set's opened pack of that type (1 normal, 2 demigod, 3 god). */
    @Nullable
    public static ResourceLocation rippedOf(String set, int tier) {
        CardCatalog.SetInfo s = CardCatalog.set(set);
        return s == null ? null : ResourceLocation.fromNamespaceAndPath(NS, set + "/riped" + (tier + 1) + "_" + s.pack());
    }

    @Nullable
    public static Item item(ResourceLocation id) {
        id = migrate(id);
        return BuiltInRegistries.ITEM.containsKey(id) ? BuiltInRegistries.ITEM.get(id) : null;
    }
}
