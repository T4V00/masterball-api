package dev.masterball.api.neoforge.platform;

import dev.masterball.api.platform.event.ClientEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** Forwards NeoForge's client events to the shared {@link ClientEvents}. */
public final class NeoForgeClientEventBridge {
    private static boolean installed, started;
    /** Per-session latch: DISCONNECT is delivered at most once per JOIN, like Fabric's pending flag. */
    private static boolean inSession;

    private NeoForgeClientEventBridge() {}

    public static void install(IEventBus bus) {
        if (installed) return;
        installed = true;
        bus.addListener(ClientTickEvent.Post.class, e -> {
            Minecraft mc = Minecraft.getInstance();
            if (!started) {
                started = true; // the first client tick happens once the game has finished starting
                ClientEvents.fireStarted(mc);
            }
            ClientEvents.fireTickEnd(mc);
        });
        bus.addListener(ClientPlayerNetworkEvent.LoggingIn.class, e -> {
            inSession = true;
            ClientEvents.fireJoin(Minecraft.getInstance());
        });
        // LoggingOut also fires for connections that never reached play (no player): Fabric's DISCONNECT does not.
        // It is posted from Minecraft.disconnect on the render thread, and some disconnect paths call that twice.
        bus.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> {
            if (e.getPlayer() == null || !inSession) return;
            inSession = false;
            ClientEvents.fireDisconnect(Minecraft.getInstance());
        });
        bus.addListener(ItemTooltipEvent.class, e -> ClientEvents.fireTooltip(e.getItemStack(), e.getContext(), e.getFlags(), e.getToolTip()));
        bus.addListener(RenderGuiEvent.Post.class, e -> ClientEvents.fireHud(e.getGuiGraphics(), e.getPartialTick()));
        bus.addListener(ScreenEvent.Render.Post.class, e ->
                ClientEvents.fireScreenRender(e.getScreen(), e.getGuiGraphics(), e.getMouseX(), e.getMouseY(), e.getPartialTick()));
        bus.addListener(RenderLevelStageEvent.class, e -> {
            boolean entities = e.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES;
            if (!entities && e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            // render-type stages (AFTER_TRANSLUCENT_BLOCKS) get no pose stack; the camera transform is already on the
            // global model-view stack there, so an identity stack matches Fabric's WorldRenderContext.matrixStack()
            var pose = e.getPoseStack() != null ? e.getPoseStack() : new com.mojang.blaze3d.vertex.PoseStack();
            var ctx = new ClientEvents.WorldRender(pose, e.getCamera(), buffers, e.getPartialTick(), mc.level);
            if (entities) {
                // vanilla flushes the entity buffers itself after this stage (translucent layers later): don't flush early
                ClientEvents.fireWorldAfterEntities(ctx);
            } else {
                ClientEvents.fireWorldAfterTranslucent(ctx);
                buffers.endBatch(); // nothing flushes this buffer again before the next frame
            }
        });
    }
}
