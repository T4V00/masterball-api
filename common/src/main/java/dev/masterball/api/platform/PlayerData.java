package dev.masterball.api.platform;

import net.minecraft.world.entity.player.Player;

/** Handle to data stored on each player (Fabric attachment / NeoForge data attachment). */
public interface PlayerData<T> {
    /** The player's value, created with the initial value if it does not exist yet. */
    T get(Player player);

    void set(Player player, T value);
}
