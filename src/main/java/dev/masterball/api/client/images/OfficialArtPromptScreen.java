package dev.masterball.api.client.images;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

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
    private final List<OrderedText> lines = new ArrayList<>();
    private final List<Integer> colors = new ArrayList<>();
    private int textTop;
    private ImageDownloader.ManifestStatus shownStatus;
    private long shownFree;

    public OfficialArtPromptScreen(@Nullable Screen parent) {
        super(Text.translatable(K + "title"));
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
        add(Text.translatable(K + "question").formatted(Formatting.BOLD), w, 0xFFFFFFFF);
        addGap();
        add(Text.translatable(K + "body", ImageDownloader.sizeText().copy().formatted(Formatting.YELLOW), ImageDownloader.FOLDER), w, 0xFFDDDDDD);
        addGap();
        add(Text.translatable(K + "body2"), w, 0xFFAAAAAA);
        if (shownFree > 0) add(Text.translatable(K + "free_space", ImageDownloader.formatSize(shownFree)), w, 0xFF888888);
        if (unavailable) {
            addGap();
            add(Text.translatable(K + "unavailable"), w, 0xFFFF7070);
        } else if (shownStatus == ImageDownloader.ManifestStatus.ERROR) {
            addGap();
            add(Text.translatable(K + "offline", ImageDownloader.manifestError()), w, 0xFFFFC060);
        }

        int textH = 20 + lines.size() * 10;
        int buttonsH = unavailable ? 20 : 44;
        textTop = Math.max(8, (height - textH - 12 - buttonsH) / 2);
        int y = Math.min(height - buttonsH - 6, textTop + textH + 12);
        int x0 = width / 2 - BTN_W - GAP / 2;
        if (!unavailable) {
            addDrawableChild(ButtonWidget.builder(Text.translatable(K + "download").formatted(Formatting.GREEN), b -> {
                ImageDownloader.requestDownload();
                client.setScreen(parent);
            }).dimensions(x0, y, BTN_W * 2 + GAP, 20).build());
            y += 24;
        }
        addDrawableChild(ButtonWidget.builder(Text.translatable(K + "no"), b -> {
            ImageDownloader.decline();
            client.setScreen(parent);
        }).dimensions(x0, y, BTN_W, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.translatable(K + "later"), b -> close())
                .dimensions(x0 + BTN_W + GAP, y, BTN_W, 20).build());
    }

    private void add(Text text, int w, int color) {
        for (OrderedText line : textRenderer.wrapLines(text, w)) {
            lines.add(line);
            colors.add(color);
        }
    }

    private void addGap() {
        lines.add(OrderedText.EMPTY);
        colors.add(0);
    }

    @Override
    public void tick() {
        super.tick();
        // the manifest (real size) or the free space arrived from the background thread: lay the text out again
        if (ImageDownloader.manifestStatus() != shownStatus || ImageDownloader.freeSpace() != shownFree) clearAndInit();
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        int cx = width / 2;
        ctx.drawCenteredTextWithShadow(textRenderer, title.copy().formatted(Formatting.BOLD), cx, textTop, 0xFFFFD34D);
        int y = textTop + 20;
        for (int i = 0; i < lines.size(); i++) {
            ctx.drawCenteredTextWithShadow(textRenderer, lines.get(i), cx, y, colors.get(i));
            y += 10;
        }
    }

    /** Esc / "Ask me later": nothing is saved, the question comes back on the next launch. */
    @Override
    public void close() {
        ImageDownloader.askLater();
        client.setScreen(parent);
    }
}
