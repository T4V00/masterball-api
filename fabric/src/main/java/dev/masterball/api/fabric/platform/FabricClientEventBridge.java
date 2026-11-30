package dev.masterball.api.fabric.platform;

import dev.masterball.api.platform.event.ClientEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;

import java.util.concurrent.atomic.AtomicBoolean;

/** Forwards Fabric's client events to the shared {@link ClientEvents}. */
public final class FabricClientEventBridge {
    private static boolean installed;
    /** 0.4.0: a DISCONNECT reported off the render thread that has not been delivered yet. */
    private static final AtomicBoolean PENDING_DISCONNECT = new AtomicBoolean();

    private FabricClientEventBridge() {}

    public static void install() {
        if (installed) return;
        installed = true;
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            deliverPendingDisconnect(client);
            ClientEvents.fireTickEnd(client);
        });
        ClientLifecycleEvents.CLIENT_STARTED.register(ClientEvents::fireStarted);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            deliverPendingDisconnect(client); // the previous world's DISCONNECT always runs before the next JOIN
            ClientEvents.fireJoin(client);
        });
        // 0.4.0: on a remote server Fabric fires DISCONNECT from Connection.channelInactive, i.e. on the Netty thread;
        // listeners clear render-thread state (screens, client caches), so the event is delivered on the render thread.
        // Minecraft.disconnect calls dropAllTasks(), which can throw away a task queued with client.execute, so the
        // off-thread case also sets a flag that the next client tick and the next JOIN deliver: whichever comes first
        // fires it, exactly once, on the render thread. Already on it (singleplayer, the game's own disconnect): at once.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (client.isSameThread()) {
                PENDING_DISCONNECT.set(false); // this delivery covers an undelivered earlier one too
                ClientEvents.fireDisconnect(client);
            } else {
                PENDING_DISCONNECT.set(true);
                client.execute(() -> deliverPendingDisconnect(client));
            }
        });
        ItemTooltipCallback.EVENT.register(ClientEvents::fireTooltip);
        HudRenderCallback.EVENT.register(ClientEvents::fireHud);
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) ->
                ScreenEvents.afterRender(screen).register(ClientEvents::fireScreenRender));
        WorldRenderEvents.AFTER_ENTITIES.register(ctx -> ClientEvents.fireWorldAfterEntities(state(ctx)));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> ClientEvents.fireWorldAfterTranslucent(state(ctx)));
    }

    /** Fires a pending off-thread DISCONNECT once, only on the render thread (a no-op when none is pending). */
    private static void deliverPendingDisconnect(Minecraft client) {
        if (client.isSameThread() && PENDING_DISCONNECT.compareAndSet(true, false)) ClientEvents.fireDisconnect(client);
    }

    private static ClientEvents.WorldRender state(WorldRenderContext ctx) {
        return new ClientEvents.WorldRender(ctx.matrixStack(), ctx.camera(), ctx.consumers(), ctx.tickCounter(), ctx.world());
    }
}
