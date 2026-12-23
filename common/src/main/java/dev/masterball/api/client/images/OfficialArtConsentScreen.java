package dev.masterball.api.client.images;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * art: the official art question (2.0 art contract, 3.3), opened once by {@link OfficialArt#promptIfNeeded} the first time
 * the player opens a card screen while the answer is still "ask". Nothing is downloaded unless the player picks one of
 * the two download answers. "Not now" (and Esc) keeps "ask": the question may come back next session.
 */
public class OfficialArtConsentScreen extends Screen {
    private static final String K = "masterball.art.official.consent.";
    private static final int TEXT_W = 320, BTN_W = 150, GAP = 4;

    @Nullable
    private final Screen parent;
    private final List<FormattedCharSequence> lines = new ArrayList<>();
    private final List<Integer> colors = new ArrayList<>();
    private int textTop;

    public OfficialArtConsentScreen(@Nullable Screen parent) {
        super(Component.translatable(K + "title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        OfficialArt.askedThisSession();
        int w = Math.min(TEXT_W, width - 32);
        lines.clear();
        colors.clear();
        add(Component.translatable(K + "question").withStyle(ChatFormatting.BOLD), w, 0xFFFFFFFF);
        gap();
        add(Component.translatable(K + "body", Component.translatable(K + "per_set").withStyle(ChatFormatting.YELLOW)), w, 0xFFDDDDDD);
        gap();
        add(Component.translatable(K + "sources"), w, 0xFFBBBBBB);
        gap();
        long cap = OfficialArt.capBytes();
        add(Component.translatable(K + "storage", "masterball/art",
                cap <= 0 ? Component.translatable("masterball.art.official.cap.none") : Component.literal(OfficialArtScreen.size(cap))), w, 0xFFAAAAAA);
        add(Component.translatable(K + "fallback"), w, 0xFF888888);

        int textH = 20 + lines.size() * 10;
        int buttonsH = 20 + 24 + 24;
        textTop = Math.max(8, (height - textH - 12 - buttonsH) / 2);
        int y = Math.min(height - buttonsH - 6, textTop + textH + 12);
        int x0 = width / 2 - BTN_W - GAP / 2;
        addRenderableWidget(Button.builder(Component.translatable(K + "all").withStyle(ChatFormatting.GREEN), b -> {
            OfficialArt.setConsent(OfficialArt.Consent.ALL);
            minecraft.setScreen(parent);
        }).tooltip(Tooltip.create(Component.translatable(K + "all.tip"))).bounds(x0, y, BTN_W * 2 + GAP, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable(K + "choose"), b -> {
            OfficialArt.setConsent(OfficialArt.Consent.SETS);
            minecraft.setScreen(OfficialArt.settingsScreen(parent));
        }).tooltip(Tooltip.create(Component.translatable(K + "choose.tip"))).bounds(x0, y, BTN_W, 20).build());
        addRenderableWidget(Button.builder(Component.translatable(K + "later"), b -> onClose())
                .tooltip(Tooltip.create(Component.translatable(K + "later.tip"))).bounds(x0 + BTN_W + GAP, y, BTN_W, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.translatable(K + "never"), b -> {
            OfficialArt.setConsent(OfficialArt.Consent.OFF);
            minecraft.setScreen(parent);
        }).tooltip(Tooltip.create(Component.translatable(K + "never.tip"))).bounds(x0, y, BTN_W * 2 + GAP, 20).build());
    }

    private void add(Component text, int w, int color) {
        for (FormattedCharSequence line : font.split(text, w)) {
            lines.add(line);
            colors.add(color);
        }
    }

    private void gap() {
        lines.add(FormattedCharSequence.EMPTY);
        colors.add(0);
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

    /** Esc / "Not now": stays "ask". */
    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
