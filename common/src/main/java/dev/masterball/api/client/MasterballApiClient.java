package dev.masterball.api.client;

import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.FoilPattern;
import dev.masterball.api.card.PrintVariant;
import dev.masterball.api.card.Rarity;
import dev.masterball.api.card.RarityData;
import dev.masterball.api.client.images.ImageDownloader;
import dev.masterball.api.item.CardItems;
import dev.masterball.api.platform.ClientPlatform;
import dev.masterball.api.platform.event.ClientEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

/** Shared client init, called by the loader client entry point (fabric / neoforge). */
public final class MasterballApiClient {
    public static final ResourceLocation CARD_MODEL = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "item/card_template");
    public static final ResourceLocation PACK_MODEL = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "item/pack_template");

    private MasterballApiClient() {}

    public static void init() {
        // card / pack item models: each loader maps every card and pack to card_template / pack_template
        CardItemRenderer cards = new CardItemRenderer(false), packs = new CardItemRenderer(true);
        for (Item i : CardItems.cards()) ClientPlatform.INSTANCE.itemRenderer(i, cards);
        for (Item i : CardItems.aliasCards()) ClientPlatform.INSTANCE.itemRenderer(i, cards); // 1.2.1
        for (Item i : CardItems.packs()) ClientPlatform.INSTANCE.itemRenderer(i, packs);

        ClientEvents.TOOLTIP.register((stack, context, type, lines) -> {
            if (!CardInfo.isCard(stack)) return;
            Rarity r = Rarity.of(stack);
            RarityData.CardData data = RarityData.card(CardInfo.id(stack));
            MutableComponent rl = r.displayName().copy().withColor(r.color & 0xFFFFFF);
            if (data.secret()) rl.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY)).append(Component.translatable("masterball.rarity.secret").withStyle(ChatFormatting.GOLD));
            lines.add(rl);
            Component variant = PrintVariant.label(stack);
            FoilPattern foil = PrintVariant.foilOf(stack);
            if (variant != null || foil != null) {
                MutableComponent vl = Component.empty();
                if (variant != null) vl.append(variant.copy().withStyle(ChatFormatting.AQUA));
                if (foil != null) vl.append(Component.literal(variant != null ? " · " : "").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.translatable("masterball.foil.label", foil.displayName()).withStyle(ChatFormatting.GRAY));
                lines.add(vl);
            }
            if (Screen.hasShiftDown()) {
                lines.add(r.description().copy().withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
                PrintVariant pv = PrintVariant.of(stack);
                if (pv != PrintVariant.STANDARD) lines.add(pv.description().copy().withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
                if (foil != null) lines.add(foil.description().copy().withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
            } else {
                lines.add(Component.translatable("masterball.rarity.shift").withStyle(ChatFormatting.DARK_GRAY));
            }
        });

        ClientEvents.STARTED.register(client -> {
            // art: the old 3 GB bundle (ImageDownloader) is no longer offered or resumed; an installed PKMNTCGART is still read
            // (ImageSources). Official art now comes per set on demand, only with the player's consent (OfficialArt).
            ImageDownloader.start(); // art: now only reads an installed PKMNTCGART (it can be deleted from the Official art screen)
            dev.masterball.api.client.images.OfficialArt.init();
            dev.masterball.api.client.images.PackArt.register(); // art: pack wrapper / sealed product post-processing
            dev.masterball.api.client.images.ImagePrewarmer.start(); // downscaled versions in the background
            // 0.4.0: read-only registry consistency check, once after the game has loaded (see diag.RegistryAudit)
            dev.masterball.api.diag.RegistryAudit.runLogged("client");
        });
        ClientEvents.TICK_END.register(dev.masterball.api.client.images.CardTextures::endTick);
        // art: downloaded official images are registered a few per tick (listing + texture release). The title-screen
        // question is gone: OfficialArt.promptIfNeeded asks once, when the player first opens a card screen.
        ClientEvents.TICK_END.register(dev.masterball.api.client.images.OfficialArt::clientTick);
        // after F3+T or a reload, check again which images are available
        ClientPlatform.INSTANCE.clientReloadListener(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "card_images"), manager -> {
            dev.masterball.api.client.images.ImageSources.refresh();
            dev.masterball.api.client.images.OfficialArt.onReload(); // art: list the art folders again
            // 1.4.0: free the card / pack textures (they load again on their next draw) instead of only forgetting them:
            // the vanilla reload would decode them all again and they would stay in VRAM out of the LRU's reach
            dev.masterball.api.client.images.CardTextures.releaseAll(net.minecraft.client.Minecraft.getInstance());
            // generated faces print a few translated words (HP, TRAINER...): repaint them after a language change
            dev.masterball.api.client.art.OriginalArt.clearCache();
            // original mode: save the faces of the (possibly new) language to the disk cache in the background
            dev.masterball.api.client.images.ImagePrewarmer.startOriginal();
        });
        // official art download status on the main menu (and "images missing" in official mode without images)
        ClientEvents.SCREEN_RENDER.register((s, ctx, mx, my, delta) -> {
            if (!(s instanceof TitleScreen)) return;
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            // art: the on-demand official art status (the old bundle's states only while a legacy delete runs)
            boolean art = dev.masterball.api.client.images.OfficialArt.busy() || dev.masterball.api.client.images.OfficialArt.offline()
                    || dev.masterball.api.client.images.OfficialArt.diskFull();
            Component st = art ? dev.masterball.api.client.images.OfficialArt.overlayLine() : ImageDownloader.overlayStatus();
            if (st == null || st.getString().isEmpty()) return;
            ImageDownloader.State state = ImageDownloader.state();
            boolean busy = dev.masterball.api.client.images.OfficialArt.busy() || state == ImageDownloader.State.CHECKING
                    || state == ImageDownloader.State.DOWNLOADING || state == ImageDownloader.State.EXTRACTING || state == ImageDownloader.State.DELETING;
            if (busy) {
                int used = dev.masterball.api.client.images.DownloadBar.draw(ctx, client.font,
                        Component.literal("MasterBall Traders API: ").append(st), 4, 4, Math.min(260, s.width - 8));
                dev.masterball.api.client.images.DownloadBar.drawTotal(ctx, client.font, 4, 4 + used, Math.min(260, s.width - 8));
            } else {
                ctx.drawString(client.font, Component.literal("MasterBall Traders API: ").append(st), 4, 4, 0xFFFF7070);
            }
        });
        // the download keeps running in the background while playing: show its progress bar on the HUD too
        ClientEvents.HUD.register((ctx, tickCounter) -> {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.options.hideGui || !dev.masterball.api.client.images.DownloadBar.active()) return;
            Component st = dev.masterball.api.client.images.OfficialArt.busy()
                    ? dev.masterball.api.client.images.OfficialArt.overlayLine() : ImageDownloader.overlayStatus();
            int used = dev.masterball.api.client.images.DownloadBar.draw(ctx, mc.font,
                    st == null ? Component.empty() : st, 4, 4, Math.min(200, ctx.guiWidth() / 3));
            dev.masterball.api.client.images.DownloadBar.drawTotal(ctx, mc.font, 4, 4 + used, Math.min(200, ctx.guiWidth() / 3));
        });
    }
}
