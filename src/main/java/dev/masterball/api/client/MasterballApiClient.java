package dev.masterball.api.client;

import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.FoilPattern;
import dev.masterball.api.card.PrintVariant;
import dev.masterball.api.card.Rarity;
import dev.masterball.api.card.RarityData;
import dev.masterball.api.client.images.ImageDownloader;
import dev.masterball.api.item.CardItems;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.item.Item;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

public class MasterballApiClient implements ClientModInitializer {
    public static final Identifier CARD_MODEL = Identifier.of(CardInfo.NS, "item/card_template");
    public static final Identifier PACK_MODEL = Identifier.of(CardInfo.NS, "item/pack_template");

    @Override
    public void onInitializeClient() {
        // One model per card/pack without writing 12,800 JSON files: they all use the matching template
        ModelLoadingPlugin.register(ctx -> ctx.resolveModel().register(rc -> {
            Identifier id = rc.id();
            if (!CardInfo.NS.equals(id.getNamespace()) || !id.getPath().startsWith("item/")) return null;
            Identifier item = Identifier.of(CardInfo.NS, id.getPath().substring(5));
            if (CardInfo.isCard(item)) return rc.getOrLoadModel(CARD_MODEL);
            if (CardInfo.packTier(item) >= 0) return rc.getOrLoadModel(PACK_MODEL);
            return null;
        }));
        CardItemRenderer cards = new CardItemRenderer(false), packs = new CardItemRenderer(true);
        for (Item i : CardItems.cards()) BuiltinItemRendererRegistry.INSTANCE.register(i, cards);
        for (Item i : CardItems.packs()) BuiltinItemRendererRegistry.INSTANCE.register(i, packs);

        ItemTooltipCallback.EVENT.register((stack, context, type, lines) -> {
            if (!CardInfo.isCard(stack)) return;
            Rarity r = Rarity.of(stack);
            RarityData.CardData data = RarityData.card(CardInfo.id(stack));
            MutableText rl = r.displayName().copy().withColor(r.color & 0xFFFFFF);
            if (data.secret()) rl.append(Text.literal(" · ").formatted(Formatting.DARK_GRAY)).append(Text.translatable("masterball.rarity.secret").formatted(Formatting.GOLD));
            lines.add(rl);
            Text variant = PrintVariant.label(stack);
            FoilPattern foil = PrintVariant.foilOf(stack);
            if (variant != null || foil != null) {
                MutableText vl = Text.empty();
                if (variant != null) vl.append(variant.copy().formatted(Formatting.AQUA));
                if (foil != null) vl.append(Text.literal(variant != null ? " · " : "").formatted(Formatting.DARK_GRAY))
                        .append(Text.translatable("masterball.foil.label", foil.displayName()).formatted(Formatting.GRAY));
                lines.add(vl);
            }
            if (Screen.hasShiftDown()) {
                lines.add(r.description().copy().formatted(Formatting.DARK_GRAY, Formatting.ITALIC));
                PrintVariant pv = PrintVariant.of(stack);
                if (pv != PrintVariant.STANDARD) lines.add(pv.description().copy().formatted(Formatting.DARK_GRAY, Formatting.ITALIC));
                if (foil != null) lines.add(foil.description().copy().formatted(Formatting.DARK_GRAY, Formatting.ITALIC));
            } else {
                lines.add(Text.translatable("masterball.rarity.shift").formatted(Formatting.DARK_GRAY));
            }
        });

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            ImageDownloader.start(); // never downloads by itself: only resumes a download the player agreed to
            dev.masterball.api.client.images.ImagePrewarmer.start(); // downscaled versions in the background
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(dev.masterball.api.client.images.CardTextures::endTick);
        // first title screen once the game has finished loading: ask whether to download the official card art
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.currentScreen instanceof TitleScreen title && client.getOverlay() == null && ImageDownloader.shouldPrompt())
                client.setScreen(new dev.masterball.api.client.images.OfficialArtPromptScreen(title));
        });
        // after F3+T or a reload, check again which images are available
        net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.resource.ResourceType.CLIENT_RESOURCES).registerReloadListener(
                new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
                    @Override public Identifier getFabricId() { return Identifier.of(CardInfo.NS, "card_images"); }
                    @Override public void reload(net.minecraft.resource.ResourceManager manager) {
                        dev.masterball.api.client.images.ImageSources.refresh();
                        dev.masterball.api.client.images.CardTextures.forgetLoaded();
                        // generated faces print a few translated words (HP, TRAINER...): repaint them after a language change
                        dev.masterball.api.client.art.OriginalArt.clearCache();
                    }
                });
        // official art download status on the main menu (and "images missing" in official mode without images)
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof TitleScreen)) return;
            ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> {
                Text st = ImageDownloader.overlayStatus();
                if (st == null || st.getString().isEmpty()) return;
                ImageDownloader.State state = ImageDownloader.state();
                boolean busy = state == ImageDownloader.State.CHECKING || state == ImageDownloader.State.DOWNLOADING
                        || state == ImageDownloader.State.EXTRACTING || state == ImageDownloader.State.DELETING;
                if (busy) {
                    dev.masterball.api.client.images.DownloadBar.draw(ctx, client.textRenderer,
                            Text.literal("MasterBall Traders API: ").append(st), 4, 4, Math.min(260, s.width - 8));
                } else {
                    ctx.drawTextWithShadow(client.textRenderer, Text.literal("MasterBall Traders API: ").append(st), 4, 4, 0xFFFF7070);
                }
            });
        });
        // the download keeps running in the background while playing: show its progress bar on the HUD too
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register((ctx, tickCounter) -> {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc.options.hudHidden || !dev.masterball.api.client.images.DownloadBar.active()) return;
            Text st = ImageDownloader.overlayStatus();
            dev.masterball.api.client.images.DownloadBar.draw(ctx, mc.textRenderer,
                    st == null ? Text.empty() : st, 4, 4, Math.min(200, ctx.getScaledWindowWidth() / 3));
        });
    }
}
