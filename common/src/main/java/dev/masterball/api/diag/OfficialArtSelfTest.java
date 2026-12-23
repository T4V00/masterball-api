package dev.masterball.api.diag;

import dev.masterball.api.card.ArtSources;
import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.platform.Platform;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * art: selftest of the opt-in official art download (2.0 art contract, CLIENT row). Meant for MasterBall Traders Co.'s
 * selftest (a step calling {@link #run()}); throws IllegalStateException on a failure, returns a one-line summary.
 * <ol>
 *   <li>the engine ({@code client.images.ArtEngineSelfTest}, pure Java, runs on a dedicated server too): sniffing,
 *       allowlist, URL fallback, per-host limits, cooldowns, offline simulation, cache cap eviction;</li>
 *   <li>the shipped URL list: every URL is https on the allowlist and has an extension with a decode path (jpg/jpeg/png/webp,
 *       or none: the decoder sniffs the bytes anyway); counts per format and how many cards / packs have at least one source;</li>
 *   <li>on a client (or integrated server) only: decoding generated PNG / JPEG / WEBP samples and the texture-id plumbing
 *       ({@code client.images.ArtClientSelfTest}, loaded reflectively so a dedicated server never touches client classes).</li>
 * </ol>
 */
public final class OfficialArtSelfTest {
    private OfficialArtSelfTest() {}

    public static String run() {
        List<String> parts = new ArrayList<>();
        try {
            parts.add("engine: " + dev.masterball.api.client.images.ArtEngineSelfTest.run());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("official_art: engine selftest error " + e, e);
        }
        parts.add("urls: " + urls());
        if (Platform.INSTANCE.isClient()) {
            try {
                Object r = Class.forName("dev.masterball.api.client.images.ArtClientSelfTest").getMethod("run").invoke(null);
                parts.add("client: " + r);
            } catch (java.lang.reflect.InvocationTargetException e) {
                Throwable c = e.getCause();
                if (c instanceof IllegalStateException ise) throw ise;
                throw new IllegalStateException("official_art: client selftest error " + c, c);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("official_art: client selftest missing " + e, e);
            }
        } else {
            parts.add("client: skipped (dedicated server)");
        }
        return String.join(" | ", parts);
    }

    private static String urls() {
        ArtSources.load();
        if (ArtSources.version().isEmpty()) throw new IllegalStateException("official_art: " + ArtSources.FILE + " missing from the jar");
        Map<String, Integer> formats = new TreeMap<>();
        int cards = 0, cardsWith = 0, packs = 0, packsWith = 0, products = 0, productsWith = 0, urls = 0;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            for (String leaf : s.cards().keySet()) {
                cards++;
                List<URI> l = ArtSources.card(s.id(), leaf);
                if (!l.isEmpty()) cardsWith++;
                urls += checkAll(l, formats, s.id() + "/" + leaf);
            }
            packs++;
            List<URI> p = ArtSources.product(s.id(), "booster_pack");
            if (!p.isEmpty()) packsWith++;
            urls += checkAll(p, formats, s.id() + "/booster_pack");
            for (String key : ArtSources.productKeys(s.id())) {
                if ("booster_pack".equals(key)) continue;
                products++;
                List<URI> l = ArtSources.product(s.id(), key);
                if (!l.isEmpty()) productsWith++;
                urls += checkAll(l, formats, s.id() + "/" + key);
            }
        }
        if (cards > 0 && cardsWith * 100L / cards < 99)
            throw new IllegalStateException("official_art: only " + cardsWith + "/" + cards + " cards have an art source");
        return String.format(Locale.ROOT, "%s, cards %d/%d, packs %d/%d, products %d/%d, %d urls %s", ArtSources.version(),
                cardsWith, cards, packsWith, packs, productsWith, products, urls, formats);
    }

    private static int checkAll(List<URI> l, Map<String, Integer> formats, String what) {
        for (URI u : l) {
            if (!"https".equals(u.getScheme()) || u.getHost() == null || !ArtSources.ALLOWED_HOSTS.contains(u.getHost().toLowerCase(Locale.ROOT)))
                throw new IllegalStateException("official_art: " + what + " has a URL off the allowlist: " + u);
            String p = u.getPath().toLowerCase(Locale.ROOT);
            String last = p.substring(p.lastIndexOf('/') + 1);
            // no extension (e.g. images.scrydex.com/.../large, served as PNG): the decoder sniffs the bytes anyway
            String ext = last.contains(".") ? last.substring(last.lastIndexOf('.') + 1) : "sniffed";
            if (!List.of("jpg", "jpeg", "png", "webp", "sniffed").contains(ext))
                throw new IllegalStateException("official_art: " + what + " has a URL with no decode path: " + u);
            formats.merge(ext, 1, Integer::sum);
        }
        return l.size();
    }
}
