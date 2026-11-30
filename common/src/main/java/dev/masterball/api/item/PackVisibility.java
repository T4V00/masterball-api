package dev.masterball.api.item;

import dev.masterball.api.ApiConfig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.4.0: booster packs hidden from the creative inventory (tabs and search) and from recipe viewers (REI, JEI, EMI)
 * unless {@code showPacksInCreativeAndRecipeViewers} is on in config/masterball-api.json (default off).
 * <p>
 * Covers every {@link PackItem} of the API plus the pack items other mods register here with
 * {@link #registerPack(Item)} (e.g. MasterBall Traders Co.'s premium pack). Hidden packs still exist, open and can be
 * given with commands; they are only kept out of the menus:
 * <ul>
 *   <li>creative: the mods leave them out of their tabs when {@link #hidden()} is true (an item in no tab is not in
 *       the creative search either);</li>
 *   <li>recipe viewers: TagGroupLoaderMixin adds them to the conventional tag {@code c:hidden_from_recipe_viewers},
 *       and on Fabric the soft REI plugin also removes them from REI's entry list.</li>
 * </ul>
 */
public final class PackVisibility {
    private static final Set<Item> EXTRA = ConcurrentHashMap.newKeySet();

    private PackVisibility() {}

    /** true = packs are hidden from creative and recipe viewers (the default). */
    public static boolean hidden() {
        return ApiConfig.packsHidden();
    }

    /** Registers another mod's booster pack item so it is hidden together with the API packs. */
    public static void registerPack(Item item) {
        if (item != null) EXTRA.add(item);
    }

    /** true if this item is a booster pack (an API pack or a registered one), whatever the option. */
    public static boolean isPack(Item item) {
        return item instanceof PackItem || (item != null && EXTRA.contains(item));
    }

    public static boolean isPack(ItemStack stack) {
        return stack != null && !stack.isEmpty() && isPack(stack.getItem());
    }

    /** Every booster pack item: the API packs, then the registered ones. */
    public static List<Item> allPacks() {
        List<Item> out = new ArrayList<>(CardItems.packs());
        out.addAll(EXTRA);
        return Collections.unmodifiableList(out);
    }
}
