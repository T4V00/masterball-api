package dev.masterball.api.platform.event;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Client-only events. Only register from client code. */
public final class ClientEvents {
    private ClientEvents() {}

    public static final Event<Consumer<Minecraft>> TICK_END = new Event<>();
    /** The game finished starting (once). */
    public static final Event<Consumer<Minecraft>> STARTED = new Event<>();
    /** Joined a world / server (the connection is ready). */
    public static final Event<Consumer<Minecraft>> JOIN = new Event<>();
    /** Left a world / server. */
    public static final Event<Consumer<Minecraft>> DISCONNECT = new Event<>();
    public static final Event<Tooltip> TOOLTIP = new Event<>();
    /** HUD drawing, after the vanilla HUD. */
    public static final Event<BiConsumer<GuiGraphics, DeltaTracker>> HUD = new Event<>();
    /** After any screen was drawn. */
    public static final Event<ScreenRender> SCREEN_RENDER = new Event<>();
    /** World rendering, after entities (and block entities) were drawn. */
    public static final Event<Consumer<WorldRender>> WORLD_AFTER_ENTITIES = new Event<>();
    /** World rendering, after translucent terrain was drawn. */
    public static final Event<Consumer<WorldRender>> WORLD_AFTER_TRANSLUCENT = new Event<>();

    @FunctionalInterface
    public interface Tooltip {
        void append(ItemStack stack, Item.TooltipContext context, TooltipFlag flag, List<Component> lines);
    }

    @FunctionalInterface
    public interface ScreenRender {
        void render(Screen screen, GuiGraphics graphics, int mouseX, int mouseY, float delta);
    }

    /**
     * World render state. The pose stack is in camera space (world position = minus camera position);
     * consumers can be null on some loaders/stages, check before use.
     */
    public record WorldRender(PoseStack poseStack, Camera camera, @Nullable MultiBufferSource consumers, DeltaTracker tickCounter, ClientLevel level) {}

    // ------------------------------------------------------------------ fire methods (loader modules only)

    public static void fireTickEnd(Minecraft mc) { for (var l : TICK_END.listeners()) l.accept(mc); }

    public static void fireStarted(Minecraft mc) { for (var l : STARTED.listeners()) l.accept(mc); }

    public static void fireJoin(Minecraft mc) { for (var l : JOIN.listeners()) l.accept(mc); }

    public static void fireDisconnect(Minecraft mc) { for (var l : DISCONNECT.listeners()) l.accept(mc); }

    public static void fireTooltip(ItemStack stack, Item.TooltipContext context, TooltipFlag flag, List<Component> lines) {
        for (var l : TOOLTIP.listeners()) l.append(stack, context, flag, lines);
    }

    public static void fireHud(GuiGraphics graphics, DeltaTracker delta) { for (var l : HUD.listeners()) l.accept(graphics, delta); }

    public static void fireScreenRender(Screen screen, GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        for (var l : SCREEN_RENDER.listeners()) l.render(screen, graphics, mouseX, mouseY, delta);
    }

    public static void fireWorldAfterEntities(WorldRender ctx) { for (var l : WORLD_AFTER_ENTITIES.listeners()) l.accept(ctx); }

    public static void fireWorldAfterTranslucent(WorldRender ctx) { for (var l : WORLD_AFTER_TRANSLUCENT.listeners()) l.accept(ctx); }
}
