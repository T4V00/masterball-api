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

/** Forwards Fabric's client events to the shared {@link ClientEvents}. */
public final class FabricClientEventBridge {
    private static boolean installed;

    private FabricClientEventBridge() {}

    public static void install() {
        if (installed) return;
        installed = true;
        ClientTickEvents.END_CLIENT_TICK.register(ClientEvents::fireTickEnd);
        ClientLifecycleEvents.CLIENT_STARTED.register(ClientEvents::fireStarted);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> ClientEvents.fireJoin(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientEvents.fireDisconnect(client));
        ItemTooltipCallback.EVENT.register(ClientEvents::fireTooltip);
        HudRenderCallback.EVENT.register(ClientEvents::fireHud);
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) ->
                ScreenEvents.afterRender(screen).register(ClientEvents::fireScreenRender));
        WorldRenderEvents.AFTER_ENTITIES.register(ctx -> ClientEvents.fireWorldAfterEntities(state(ctx)));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> ClientEvents.fireWorldAfterTranslucent(state(ctx)));
    }

    private static ClientEvents.WorldRender state(WorldRenderContext ctx) {
        return new ClientEvents.WorldRender(ctx.matrixStack(), ctx.camera(), ctx.consumers(), ctx.tickCounter(), ctx.world());
    }
}
