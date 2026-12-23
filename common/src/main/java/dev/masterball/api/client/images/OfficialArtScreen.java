package dev.masterball.api.client.images;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.card.CardCatalog;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * art: the official art settings (2.0 art contract, 3.3 UI): consent mode (all / chosen sets / off), product photos,
 * the cache cap, one row per set (have/total, size on disk, status, "Download now", "Delete", and the on/off toggle in
 * chosen-sets mode), "Delete all", deleting an old PKMNTCGART bundle, and the source credit line. Opened from MasterBall
 * Traders Co.'s options and phone ({@link OfficialArt#settingsScreen}).
 */
public class OfficialArtScreen extends Screen {
    private static final String K = "masterball.art.official.";
    private static final int[] CAPS_MB = {512, 1024, 2048, 4096, 8192, 16384, 0};

    @Nullable
    private final Screen parent;
    private SetList list;
    private EditBox filter;
    private String filterText = "";
    private OfficialArt.Consent shownConsent;
    private int listTop, listBottom, x0, w;
    /** 1.2.0: the overall bar's y and its cached state (rebuilt at most twice a second, only when something changed). */
    private int totalsY;
    @Nullable private OfficialArt.Totals totals;
    private long totalsAt, totalsStamp = Long.MIN_VALUE;
    private String totalsTitle = "", totalsSummary = "", totalsPct = "";
    private float totalsP;
    private boolean totalsWarn;
    /** 1.2.0: speed samples (cache bytes + files on disk) for the rate and ETA. */
    private long sampleAt, sampleBytes;
    private int sampleHave = -1;
    private double bytesPerSec, filesPerSec;

    public OfficialArtScreen(@Nullable Screen parent) {
        super(Component.translatable(K + "screen.title"));
        this.parent = parent;
    }

    /** "12.3 MB" / "1.4 GB". */
    public static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.ROOT, "%.1f MB", bytes / (double) (1L << 20));
        return String.format(Locale.ROOT, "%d KB", Math.max(0, bytes >> 10));
    }

    @Override
    protected void init() {
        shownConsent = OfficialArt.consent();
        w = Math.min(460, width - 20);
        x0 = (width - w) / 2;
        int half = (w - 4) / 2;
        int y = 22;
        List<OfficialArt.Consent> modes = new ArrayList<>(List.of(OfficialArt.Consent.ALL, OfficialArt.Consent.SETS, OfficialArt.Consent.OFF));
        if (shownConsent == OfficialArt.Consent.ASK) modes.add(0, OfficialArt.Consent.ASK);
        addRenderableWidget(CycleButton.<OfficialArt.Consent>builder(c -> Component.translatable(K + "mode." + c.key))
                .withValues(modes)
                .withInitialValue(shownConsent)
                .withTooltip(c -> Tooltip.create(Component.translatable(K + "mode." + c.key + ".tip")))
                .create(x0, y, half, 20, Component.translatable(K + "mode"), (b, v) -> {
                    OfficialArt.setConsent(v); // tick() rebuilds the rows (toggles) for the new mode
                }));
        int capMb = ApiConfig.INSTANCE.officialArtCacheMB;
        List<Integer> caps = new ArrayList<>();
        for (int c : CAPS_MB) caps.add(c);
        if (!caps.contains(capMb)) caps.add(0, capMb);
        addRenderableWidget(CycleButton.<Integer>builder(mb -> mb <= 0 ? Component.translatable(K + "cap.none") : Component.literal(size(mb * 1024L * 1024L)))
                .withValues(caps)
                .withInitialValue(capMb)
                .withTooltip(mb -> Tooltip.create(Component.translatable(K + "cap.tip")))
                .create(x0 + half + 4, y, half, 20, Component.translatable(K + "cap"), (b, v) -> {
                    ApiConfig.INSTANCE.officialArtCacheMB = v;
                    ApiConfig.save();
                }));
        y += 24;
        addRenderableWidget(CycleButton.onOffBuilder(OfficialArt.productsEnabled())
                .withTooltip(v -> Tooltip.create(Component.translatable(K + "products.tip")))
                .create(x0, y, half, 20, Component.translatable(K + "products"), (b, v) -> {
                    ApiConfig.INSTANCE.officialArtProducts = v;
                    ApiConfig.save();
                    CardTextures.clearExistsCache();
                }));
        filter = new EditBox(font, x0 + half + 4, y, half, 20, Component.translatable(K + "filter"));
        filter.setHint(Component.translatable(K + "filter").withStyle(ChatFormatting.DARK_GRAY));
        filter.setValue(filterText);
        filter.setResponder(s -> {
            filterText = s;
            fillList();
        });
        addRenderableWidget(filter);
        y += 24;
        totalsY = y; // 1.2.0: overall bar (title line, bar, summary line)
        y += 36;
        listTop = y + 12;
        listBottom = height - 50;
        list = new SetList(minecraft, width, Math.max(40, listBottom - listTop), listTop, 22);
        fillList();
        addRenderableWidget(list);

        int by = height - 46, third = (w - 8) / 3;
        addRenderableWidget(Button.builder(Component.translatable(K + "delete_all"), b -> confirmDeleteAll())
                .tooltip(Tooltip.create(Component.translatable(K + "delete_all.tip"))).bounds(x0, by, third, 20).build());
        @SuppressWarnings("deprecation")
        boolean oldBundle = ImageDownloader.hasDownloadedFiles();
        Button legacy = addRenderableWidget(Button.builder(Component.translatable(K + "delete_bundle"), b -> confirmDeleteBundle())
                .tooltip(Tooltip.create(Component.translatable(K + "delete_bundle.tip", ImageDownloader.FOLDER))).bounds(x0 + third + 4, by, third, 20).build());
        legacy.active = oldBundle;
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(x0 + 2 * (third + 4), by, third, 20).build());
    }

    private void fillList() {
        if (list == null) return;
        List<SetRow> rows = new ArrayList<>();
        String f = filterText.trim().toLowerCase(Locale.ROOT);
        for (CardCatalog.SetInfo s : CardCatalog.setsInDisplayOrder()) {
            if (!f.isEmpty() && !s.name().toLowerCase(Locale.ROOT).contains(f) && !s.id().contains(f) && !s.code().toLowerCase(Locale.ROOT).contains(f)) continue;
            rows.add(new SetRow(s));
        }
        list.setRows(rows);
    }

    private void confirmDeleteAll() {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) OfficialArt.deleteAll();
            minecraft.setScreen(this);
        }, Component.translatable(K + "delete_all.title"), Component.translatable(K + "delete_all.body", size(OfficialArt.cacheBytes()))));
    }

    @SuppressWarnings("deprecation")
    private void confirmDeleteBundle() {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) ImageDownloader.deleteInstalled();
            minecraft.setScreen(this);
        }, Component.translatable(K + "delete_bundle.title"), Component.translatable(K + "delete_bundle.body", ImageDownloader.FOLDER)));
    }

    @Override
    public void tick() {
        super.tick();
        if (OfficialArt.consent() != shownConsent) rebuildWidgets();
        refreshTotals(false);
    }

    /**
     * 1.2.0: recomputes the overall totals (one status per set) when the queue / disk / chosen sets changed, at most
     * every 500 ms (and every 5 s regardless, for the failure timers), and rebuilds the strings the bar draws.
     */
    private void refreshTotals(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - totalsAt < 500) return;
        long stamp = OfficialArt.changeStamp();
        if (!force && totals != null && stamp == totalsStamp && now - totalsAt < 5000) return;
        totalsStamp = stamp;
        totalsAt = now;
        OfficialArt.Totals t = totals = OfficialArt.totals();
        boolean busy = OfficialArt.busy();
        // speed: smoothed deltas between refreshes while downloading
        if (busy && sampleHave >= 0 && now > sampleAt) {
            double dt = (now - sampleAt) / 1000.0;
            double b = Math.max(0, t.bytes() - sampleBytes) / dt, fl = Math.max(0, t.have() - sampleHave) / dt;
            bytesPerSec = bytesPerSec <= 0 ? b : bytesPerSec * 0.7 + b * 0.3;
            filesPerSec = filesPerSec <= 0 ? fl : filesPerSec * 0.7 + fl * 0.3;
        } else if (!busy) {
            bytesPerSec = filesPerSec = 0;
        }
        sampleAt = now;
        sampleBytes = t.bytes();
        sampleHave = t.have();

        totalsP = t.total() <= 0 ? 0f : Math.min(1f, t.have() / (float) t.total());
        totalsPct = String.format(Locale.ROOT, "%.1f%%", totalsP * 100);
        totalsTitle = Component.translatable(K + (t.allSets() ? "total.title_all" : "total.title"), t.have(), t.total(), totalsPct, size(t.bytes())).getString();
        Component sum = Component.translatable(K + "total.summary", t.queued(), t.running(), t.setsDone(), t.sets(), t.failed());
        if (busy && filesPerSec > 0.01) {
            long eta = Math.round(Math.max(0, t.total() - t.have() - t.failed()) / filesPerSec);
            sum = sum.copy().append(" · ").append(Component.translatable(K + "total.speed", size(Math.round(bytesPerSec)),
                    String.format(Locale.ROOT, "%.1f", filesPerSec), eta(eta)));
        } else if (t.total() > 0 && t.have() >= t.total()) {
            sum = sum.copy().append(" · ").append(Component.translatable(K + "total.done"));
        } else if (OfficialArt.offline()) {
            sum = sum.copy().append(" · ").append(Component.translatable(K + "total.offline"));
        }
        totalsSummary = font.substrByWidth(sum, w).getString();
        totalsTitle = font.substrByWidth(Component.literal(totalsTitle), w).getString();
        totalsWarn = t.failed() > 0 || OfficialArt.offline() || OfficialArt.diskFull();
    }

    /** 1.2.0: "1h 05m" / "4m 10s" / "12s". */
    private static String eta(long s) {
        if (s >= 3600) return String.format(Locale.ROOT, "%dh %02dm", s / 3600, (s % 3600) / 60);
        if (s >= 60) return String.format(Locale.ROOT, "%dm %02ds", s / 60, s % 60);
        return s + "s";
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), width / 2, 8, 0xFFFFD34D);
        // 1.2.0: overall progress of everything (enabled sets, or every set when none is enabled)
        if (totals == null) refreshTotals(true);
        if (totals != null) {
            ctx.drawString(font, totalsTitle, x0, totalsY, totals.allSets() ? 0xFFAAAAAA : 0xFFFFE070);
            int by = totalsY + 11, bh = 10, fillW = Math.round(w * totalsP);
            ctx.fill(x0 - 1, by - 1, x0 + w + 1, by + bh + 1, 0xFF1A1A1A);
            ctx.fill(x0, by, x0 + w, by + bh, 0xFF3A3A3A);
            int col = totalsP >= 1f ? 0xFF50C050 : totals.allSets() ? 0xFF808080 : 0xFFFFB020;
            ctx.fill(x0, by, x0 + fillW, by + bh, col);
            ctx.fill(x0, by, x0 + fillW, by + 2, totalsP >= 1f ? 0xFF90F090 : 0xFFFFD970);
            ctx.drawString(font, totalsPct, x0 + (w - font.width(totalsPct)) / 2, by + 1, 0xFF000000, false);
            ctx.drawString(font, totalsSummary, x0, by + bh + 3, totalsWarn ? 0xFFFF9060 : 0xFFBBBBBB);
        }
        long cap = OfficialArt.capBytes();
        Component line = Component.translatable(K + "cache_line", size(OfficialArt.cacheBytes()),
                cap <= 0 ? Component.translatable(K + "cap.none") : Component.literal(size(cap)));
        Component st = OfficialArt.overlayLine();
        if (!st.getString().isEmpty()) line = line.copy().append(Component.literal("  ·  ").withStyle(ChatFormatting.DARK_GRAY)).append(st);
        ctx.drawString(font, font.substrByWidth(line, w).getString(), x0, listTop - 10, OfficialArt.offline() || OfficialArt.diskFull() ? 0xFFFF9060 : 0xFFCCCCCC);
        if (OfficialArt.busy()) {
            float p = OfficialArt.progress();
            ctx.fill(x0, listTop - 1, x0 + w, listTop, 0xFF3A3A3A);
            ctx.fill(x0, listTop - 1, x0 + Math.round(w * p), listTop, 0xFFFFB020);
        }
        List<net.minecraft.util.FormattedCharSequence> credit = font.split(Component.translatable(K + "credit").withStyle(ChatFormatting.DARK_GRAY), w);
        int cy = height - 22;
        for (int i = 0; i < Math.min(2, credit.size()); i++) ctx.drawCenteredString(font, credit.get(i), width / 2, cy + i * 10, 0xFF777777);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    // ------------------------------------------------------------------ the set list

    final class SetList extends ContainerObjectSelectionList<SetRow> {
        SetList(Minecraft mc, int width, int height, int y, int itemHeight) {
            super(mc, width, height, y, itemHeight);
        }

        void setRows(List<SetRow> rows) {
            replaceEntries(rows);
            setScrollAmount(getScrollAmount()); // clamps
        }

        @Override
        public int getRowWidth() {
            return w;
        }

        @Override
        protected int getScrollbarPosition() {
            return x0 + w + 4;
        }
    }

    final class SetRow extends ContainerObjectSelectionList.Entry<SetRow> {
        private final CardCatalog.SetInfo set;
        private final Button toggle, download, delete;
        private OfficialArt.SetStatus status;
        private long statusAt;

        SetRow(CardCatalog.SetInfo set) {
            this.set = set;
            toggle = Button.builder(Component.empty(), b -> {
                OfficialArt.enableSet(set.id(), !OfficialArt.enabledFor(set.id()));
                if (OfficialArt.enabledFor(set.id())) OfficialArt.requestSet(set.id());
                statusAt = 0;
            }).bounds(0, 0, 20, 20).tooltip(Tooltip.create(Component.translatable(K + "row.toggle.tip"))).build();
            download = Button.builder(Component.translatable(K + "row.download"), b -> {
                if (OfficialArt.consent() == OfficialArt.Consent.SETS && !OfficialArt.enabledFor(set.id())) OfficialArt.enableSet(set.id(), true);
                OfficialArt.requestSet(set.id());
                statusAt = 0;
            }).bounds(0, 0, 70, 20).tooltip(Tooltip.create(Component.translatable(K + "row.download.tip"))).build();
            delete = Button.builder(Component.translatable(K + "row.delete"), b -> {
                OfficialArt.deleteSet(set.id());
                statusAt = 0;
            }).bounds(0, 0, 50, 20).build();
        }

        private OfficialArt.SetStatus status() {
            long now = System.currentTimeMillis();
            if (status == null || now - statusAt > 1000) {
                status = OfficialArt.status(set.id());
                statusAt = now;
            }
            return status;
        }

        @Override
        public void render(GuiGraphics ctx, int index, int top, int left, int width, int height, int mouseX, int mouseY, boolean hovering, float partialTick) {
            OfficialArt.Consent c = OfficialArt.consent();
            boolean on = OfficialArt.enabledFor(set.id());
            OfficialArt.SetStatus st = status();
            int x = left;
            toggle.visible = c == OfficialArt.Consent.SETS;
            if (toggle.visible) {
                toggle.setMessage(Component.literal(on ? "✔" : "").withStyle(ChatFormatting.GREEN));
                toggle.setPosition(x, top);
                toggle.render(ctx, mouseX, mouseY, partialTick);
                x += 24;
            }
            delete.setPosition(left + width - 50, top);
            download.setPosition(left + width - 50 - 4 - 70, top);
            download.active = (c == OfficialArt.Consent.ALL || c == OfficialArt.Consent.SETS) && !st.complete() && st.total() > 0;
            delete.active = st.bytes() > 0;
            download.render(ctx, mouseX, mouseY, partialTick);
            delete.render(ctx, mouseX, mouseY, partialTick);
            int textRight = left + width - 50 - 4 - 70 - 6;
            Component name = Component.literal(set.name()).withStyle(on ? ChatFormatting.WHITE : ChatFormatting.GRAY);
            ctx.drawString(font, font.substrByWidth(name, Math.max(20, textRight - x)).getString(), x, top + 1, on ? 0xFFFFFFFF : 0xFFAAAAAA);
            Component info = info(st);
            String s = font.substrByWidth(info, Math.max(20, textRight - x)).getString();
            ctx.drawString(font, s, x, top + 11, st.complete() ? 0xFF80E080 : st.failed() > 0 ? 0xFFFFA060 : 0xFF999999);
        }

        private Component info(OfficialArt.SetStatus st) {
            Component state;
            if (st.running() || st.queued()) {
                state = Component.translatable(st.running() ? K + "row.downloading" : K + "row.queued");
                if (OfficialArt.offline()) state = Component.translatable(K + "status.offline");
            } else if (st.complete()) {
                state = Component.translatable(K + "row.done");
            } else if (st.failed() > 0) {
                state = Component.translatable(K + "row.failed", st.failed());
            } else {
                state = Component.empty();
            }
            Component base = Component.translatable(K + "row.info", st.have(), st.total(), size(st.bytes()));
            return state.getString().isEmpty() ? base : base.copy().append(" · ").append(state);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return toggle.visible ? List.of(toggle, download, delete) : List.of(download, delete);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return toggle.visible ? List.of(toggle, download, delete) : List.of(download, delete);
        }
    }
}
