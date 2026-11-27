package dev.masterball.api.client.images;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * 0.2.1: the question shown once on the first title screen after installing the API: download the official Pokémon card
 * art (~3 GB from GitHub into resourcepacks/PKMNTCGART)? "Download" / "No thanks" / "Ask me later" (Esc = later).
 * Nothing is downloaded without pressing "Download" (see {@link ImageDownloader}).
 */
public class OfficialArtPromptScreen extends Screen {
    private static final String K = "masterball.art_download.prompt.";
    private static final int TEXT_W = 300, BTN_W = 120, GAP = 4;

    @Nullable
    private final Screen parent;
    /** Text lines and their colors, laid out in init(). */
    private final List<FormattedCharSequence> lines = new ArrayList<>();
    private final List<Integer> colors = new ArrayList<>();
    private int textTop;
    private ImageDownloader.ManifestStatus shownStatus;
    private long shownFree;

    public OfficialArtPromptScreen(@Nullable Screen parent) {
        super(Component.translatable(K + "title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        ImageDownloader.markPrompted();
        ImageDownloader.checkManifest();
        shownStatus = ImageDownloader.manifestStatus();
        shownFree = ImageDownloader.freeSpace();
        boolean unavailable = shownStatus == ImageDownloader.ManifestStatus.NOT_FOUND;
        int w = Math.min(TEXT_W, width - 32);

        lines.clear();
        colors.clear();
        add(Component.translatable(K + "question").withStyle(ChatFormatting.BOLD), w, 0xFFFFFFFF);
        addGap();
        add(Component.translatable(K + "body", ImageDownloader.sizeText().copy().withStyle(ChatFormatting.YELLOW), ImageDownloader.FOLDER), w, 0xFFDDDDDD);
        addGap();
        add(Component.translatable(K + "body2"), w, 0xFFAAAAAA);
        if (shownFree > 0) add(Component.translatable(K + "free_space", ImageDownloader.formatSize(shownFree)), w, 0xFF888888);
        if (unavailable) {
            addGap();
            add(Component.translatable(K + "unavailable"), w, 0xFFFF7070);
        } else if (shownStatus == ImageDownloader.ManifestStatus.ERROR) {
            addGap();
            add(Component.translatable(K + "offline", ImageDownloader.manifestError()), w, 0xFFFFC060);
        }

        int textH = 20 + lines.size() * 10;
        int buttonsH = unavailable ? 20 : 44;
        textTop = Math.max(8, (height - textH - 12 - buttonsH) / 2);
        int y = Math.min(height - buttonsH - 6, textTop + textH + 12);
        int x0 = width / 2 - BTN_W - GAP / 2;
        if (!unavailable) {
            addRenderableWidget(Button.builder(Component.translatable(K + "download").withStyle(ChatFormatting.GREEN), b -> {
                ImageDownloader.requestDownload();
                minecraft.setScreen(parent);
            }).bounds(x0, y, BTN_W * 2 + GAP, 20).build());
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.translatable(K + "no"), b -> {
            ImageDownloader.decline();
            minecraft.setScreen(parent);
        }).bounds(x0, y, BTN_W, 20).build());
        addRenderableWidget(Button.builder(Component.translatable(K + "later"), b -> onClose())
                .bounds(x0 + BTN_W + GAP, y, BTN_W, 20).build());
    }

    private void add(Component text, int w, int color) {
        for (FormattedCharSequence line : font.split(text, w)) {
            lines.add(line);
            colors.add(color);
        }
    }

    private void addGap() {
        lines.add(FormattedCharSequence.EMPTY);
        colors.add(0);
    }

    @Override
    public void tick() {
        super.tick();
        // the manifest (real size) or the free space arrived from the background thread: lay the text out again
        if (ImageDownloader.manifestStatus() != shownStatus || ImageDownloader.freeSpace() != shownFree) rebuildWidgets();
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        int cx = width / 2;
        ctx.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), cx, textTop, 0xFFFFD34D);
        int y = textTop + 20;
        for (int i = 0; i < lines.size(); i++) {
            ctx.drawCenteredString(font, lines.get(i), cx, y, colors.get(i));
            y += 10;
        }
    }

    /** Esc / "Ask me later": nothing is saved, the question comes back on the next launch. */
    @Override
    public void onClose() {
        ImageDownloader.askLater();
        minecraft.setScreen(parent);
    }
}
