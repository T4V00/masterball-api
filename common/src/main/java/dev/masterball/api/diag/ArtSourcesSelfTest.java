package dev.masterball.api.diag;

import dev.masterball.api.card.ArtSources;
import dev.masterball.api.card.CardCatalog;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * art: API 2.0 headless check of data/masterball/cards/art_sources.json ({@link ArtSources}). Throws
 * IllegalStateException listing the first failures; returns a one-line summary otherwise.
 * <ol>
 *   <li>the file is present (non-empty version);</li>
 *   <li>every catalog card, every pack item (product "booster_pack") and every catalog product key of every set has at
 *       least one URL, except the gaps the file itself documents;</li>
 *   <li>every URL is https on {@link ArtSources#ALLOWED_HOSTS}; no list is longer than 4.</li>
 * </ol>
 * Pure data: no network, no client classes.
 */
public final class ArtSourcesSelfTest {
    private static final int MAX_LIST = 4;

    private ArtSourcesSelfTest() {}

    public static String run() {
        ArtSources.load();
        List<String> errors = new ArrayList<>();
        if (ArtSources.version().isEmpty()) throw new IllegalStateException("art sources: " + ArtSources.FILE + " missing or unreadable");
        Set<String> gaps = ArtSources.documentedGaps();
        int cards = 0, withArt = 0, approx = 0, products = 0, productsWithArt = 0, urls = 0, gapHits = 0;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            for (String leaf : s.cards().keySet()) {
                cards++;
                List<URI> l = ArtSources.card(s.id(), leaf);
                urls += check(s.id() + "/" + leaf, l, errors);
                if (!l.isEmpty()) withArt++;
                else if (gaps.contains(s.id() + "/" + leaf)) gapHits++;
                else errors.add("card without art source: " + s.id() + "/" + leaf);
                if (ArtSources.approximate(s.id(), leaf)) approx++;
            }
            // 1.2.1: alias leaves (CardCatalog#aliases) keep their art entries (same picture as their target)
            if (ArtSources.cardCount(s.id()) > s.cards().size() + CardCatalog.aliases(s.id()).size())
                errors.add(s.id() + ": more card entries than catalog cards");
            List<String> keys = new ArrayList<>(s.products());
            if (!keys.contains("booster_pack")) keys.add(0, "booster_pack");
            for (String k : keys) {
                products++;
                List<URI> l = ArtSources.product(s.id(), k);
                urls += check(s.id() + "/" + k, l, errors);
                if (!l.isEmpty()) productsWithArt++;
                else if (gaps.contains(s.id() + "/" + k)) gapHits++;
                else errors.add("product without art source: " + s.id() + "/" + k);
            }
        }
        if (!errors.isEmpty())
            throw new IllegalStateException(errors.size() + " art source errors, first: " + errors.subList(0, Math.min(12, errors.size())));
        return String.format(Locale.ROOT, "art sources %s: cards %d/%d (%d approximate), packs+products %d/%d, %d urls, %d documented gaps",
                ArtSources.version(), withArt, cards, approx, productsWithArt, products, urls, gapHits);
    }

    private static int check(String what, List<URI> l, List<String> errors) {
        if (l.size() > MAX_LIST) errors.add(what + ": " + l.size() + " urls (max " + MAX_LIST + ")");
        for (URI u : l) {
            if (!"https".equals(u.getScheme()) || u.getHost() == null
                    || !ArtSources.ALLOWED_HOSTS.contains(u.getHost().toLowerCase(Locale.ROOT)))
                errors.add(what + ": url not allowed " + u);
        }
        return l.size();
    }
}
