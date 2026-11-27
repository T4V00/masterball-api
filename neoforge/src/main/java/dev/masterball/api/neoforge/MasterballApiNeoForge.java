package dev.masterball.api.neoforge;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.neoforge.platform.NeoForgeEventBridge;
import dev.masterball.api.neoforge.platform.NeoForgeNet;
import dev.masterball.api.neoforge.platform.NeoForgePlatform;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * NeoForge entry point. NeoForge only accepts registrations while its registries are unfrozen (the RegisterEvent
 * window), and items need an unfrozen registry already in their constructor, so the shared init (which registers with
 * vanilla Registry.register) runs from the first RegisterEvent: every registry is unfrozen for the whole window.
 */
@Mod(MasterballApi.MOD_ID)
public final class MasterballApiNeoForge {
    private static boolean initialized;
    private static final List<Runnable> AFTER_INIT = new ArrayList<>();

    public MasterballApiNeoForge(IEventBus modBus, ModContainer container) {
        NeoForgeEventBridge.install(NeoForge.EVENT_BUS);
        NeoForgePlatform.registerListeners(modBus);
        NeoForgeNet.registerListeners(modBus);
        modBus.addListener(RegisterEvent.class, MasterballApiNeoForge::onRegister);
    }

    /**
     * For dependent mods: runs the task right after the API's shared init, inside the registration window (or
     * immediately if that already happened). Call it from the mod constructor.
     */
    public static synchronized void afterInit(Runnable task) {
        if (initialized) task.run();
        else AFTER_INIT.add(task);
    }

    private static void onRegister(RegisterEvent event) {
        synchronized (MasterballApiNeoForge.class) {
            if (initialized) return;
            initialized = true;
        }
        MasterballApi.LOGGER.debug("Running the shared init from the first RegisterEvent ({})", event.getRegistryKey().location());
        NeoForgePlatform.openRegistrationWindow();
        MasterballApi.init();
        List<Runnable> tasks;
        synchronized (MasterballApiNeoForge.class) {
            tasks = List.copyOf(AFTER_INIT);
            AFTER_INIT.clear();
        }
        tasks.forEach(Runnable::run);
    }
}
