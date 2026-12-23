package dev.masterball.api.client.images;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * art: headless checks of the official art engine (no Minecraft class, no network: a fake {@link ArtFetcher.Transport}),
 * so they run on a dedicated server too. Called by {@code dev.masterball.api.diag.OfficialArtSelfTest}. Throws
 * IllegalStateException on the first failure; returns a one-line summary.
 * <ol>
 *   <li>format sniffing by magic bytes;</li>
 *   <li>allowlist: https + allowlisted host only; a job with no allowed URL is refused; nothing else ever reaches the transport;</li>
 *   <li>fallback order: 404 marks the URL dead and the next one is used; unusable bytes, oversize and an off-allowlist redirect too;</li>
 *   <li>per-host limits: token bucket (fake clock) and at most 2 requests in flight per host;</li>
 *   <li>429 cooldowns: 3 in a row mark the host down; its job ends as a temporary failure;</li>
 *   <li>offline: connect failures on 3 hosts pause everything; enqueue stays instant and nothing is stored (the fallback stays);</li>
 *   <li>cache: cap eviction removes whole least-recently-used sets, never one used this session; unsafe names are refused.</li>
 * </ol>
 */
public final class ArtEngineSelfTest {
    private static final Set<String> HOSTS = Set.of("assets.tcgdex.net", "images.pokemontcg.io", "tcgplayer-cdn.tcgplayer.com",
            "limitlesstcg.nyc3.cdn.digitaloceanspaces.com", "raw.githubusercontent.com", "s3.limitlesstcg.com");
    static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

    private ArtEngineSelfTest() {}

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("official_art: " + what);
    }

    private static boolean waitFor(BooleanSupplier cond, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (cond.getAsBoolean()) return true;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return cond.getAsBoolean();
    }

    /** Handler that records everything; store() succeeds unless the URL path contains "bad". */
    static final class Rec implements ArtFetcher.Handler {
        final List<String> stored = Collections.synchronizedList(new ArrayList<>());
        final List<String> dead = Collections.synchronizedList(new ArrayList<>());
        final Map<String, String> done = new ConcurrentHashMap<>();

        @Override
        public boolean skip(ArtFetcher.Job job, URI url) {
            return false;
        }

        @Override
        public boolean store(ArtFetcher.Job job, URI url, byte[] data) {
            if (url.getPath().contains("bad") || ArtFetcher.sniff(data) == ArtFetcher.Format.UNKNOWN) return false;
            stored.add(job.key + "<" + url.getHost() + url.getPath());
            return true;
        }

        @Override
        public void dead(ArtFetcher.Job job, URI url) {
            dead.add(url.toString());
        }

        @Override
        public void done(ArtFetcher.Job job, boolean ok, boolean temporary) {
            done.put(job.key, ok ? "ok" : temporary ? "temp" : "failed");
        }
    }

    public static String run() throws Exception {
        List<String> notes = new ArrayList<>();
        // ---- 1. sniffing
        check(ArtFetcher.sniff(PNG_MAGIC) == ArtFetcher.Format.PNG, "png magic");
        check(ArtFetcher.sniff(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1}) == ArtFetcher.Format.JPEG, "jpeg magic");
        check(ArtFetcher.sniff(new byte[]{'R', 'I', 'F', 'F', 1, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', 'L'}) == ArtFetcher.Format.WEBP, "webp magic");
        check(ArtFetcher.sniff("GIF89a......".getBytes()) == ArtFetcher.Format.UNKNOWN, "gif is not accepted");
        check(ArtFetcher.sniff(new byte[3]) == ArtFetcher.Format.UNKNOWN && ArtFetcher.sniff(null) == ArtFetcher.Format.UNKNOWN, "short data");
        check(ArtFetcher.sniff("<html><body>404</body></html>".getBytes()) == ArtFetcher.Format.UNKNOWN, "html error page");

        // ---- 2. allowlist
        check(ArtFetcher.allowed(HOSTS, URI.create("https://assets.tcgdex.net/en/base/base1/4/high.jpg")), "tcgdex allowed");
        check(ArtFetcher.allowed(HOSTS, URI.create("https://ASSETS.TCGDEX.NET/x.png")), "host case");
        check(!ArtFetcher.allowed(HOSTS, URI.create("http://assets.tcgdex.net/x.png")), "plain http refused");
        check(!ArtFetcher.allowed(HOSTS, URI.create("https://evil.example.com/x.png")), "other host refused");
        check(!ArtFetcher.allowed(HOSTS, URI.create("https://assets.tcgdex.net.evil.com/x.png")), "suffix host refused");
        check(!ArtFetcher.allowed(HOSTS, URI.create("https://user@assets.tcgdex.net/x.png")), "user info refused");
        check(!ArtFetcher.allowed(HOSTS, URI.create("https://assets.tcgdex.net:8443/x.png")), "other port refused");
        check(!ArtFetcher.allowed(HOSTS, URI.create("file:///C:/x.png")), "file refused");

        Set<URI> seen = ConcurrentHashMap.newKeySet();
        // ---- 3. fallback order
        {
            Rec rec = new Rec();
            ArtFetcher.Transport t = (u, max) -> {
                seen.add(u);
                String p = u.getPath();
                if (p.contains("404")) return new ArtFetcher.Response(404, new byte[0], u);
                if (p.contains("big")) throw new ArtFetcher.TooLargeException("big");
                if (p.contains("redir")) return new ArtFetcher.Response(ArtFetcher.REDIRECT_BLOCKED, new byte[0], URI.create("https://evil.example.com/a.png"));
                if (p.contains("html")) return new ArtFetcher.Response(200, "<html>".getBytes(), u);
                return new ArtFetcher.Response(200, PNG_MAGIC, u);
            };
            ArtFetcher f = new ArtFetcher(HOSTS, t, rec, System::currentTimeMillis, "MasterBall art test"); // real clock: tokens refill
            try {
                check(!f.enqueue("cards", "s", "none", List.of(URI.create("http://assets.tcgdex.net/a.png"), URI.create("https://evil.example.com/a.png")), true),
                        "a job without allowed URLs is refused");
                f.enqueue("cards", "s", "a", List.of(URI.create("https://assets.tcgdex.net/404.png"), URI.create("https://images.pokemontcg.io/ok_a.png")), true);
                f.enqueue("cards", "s", "b", List.of(URI.create("https://assets.tcgdex.net/bad.png"), URI.create("https://assets.tcgdex.net/ok_b.jpg")), false);
                f.enqueue("cards", "s", "c", List.of(URI.create("https://images.pokemontcg.io/big.png"), URI.create("https://evil.example.com/x.png"),
                        URI.create("https://images.pokemontcg.io/ok_c.png")), false);
                f.enqueue("cards", "s", "d", List.of(URI.create("https://assets.tcgdex.net/redir.png"), URI.create("https://assets.tcgdex.net/html.png")), false);
                boolean finished = waitFor(() -> rec.done.size() >= 4, 10_000);
                check(finished, "fallback jobs finished (" + rec.done + ")");
                check("ok".equals(rec.done.get("a")) && rec.stored.contains("a<images.pokemontcg.io/ok_a.png"), "404 then next URL: " + rec.stored);
                check(rec.dead.contains("https://assets.tcgdex.net/404.png"), "404 recorded dead");
                check("ok".equals(rec.done.get("b")) && rec.stored.contains("b<assets.tcgdex.net/ok_b.jpg"), "unusable bytes then next URL");
                check("ok".equals(rec.done.get("c")) && rec.stored.contains("c<images.pokemontcg.io/ok_c.png"), "oversize then next URL");
                check("failed".equals(rec.done.get("d")), "redirect off the allowlist + html = failed (not temporary): " + rec.done.get("d"));
                check(!f.busy(), "idle after the jobs");
            } finally {
                f.shutdown();
            }
            notes.add("fallback ok");
        }

        // ---- 4. rate limit + in-flight cap (fake clock: no time passes unless the test moves it)
        {
            Rec rec = new Rec();
            AtomicInteger calls = new AtomicInteger(), inFlight = new AtomicInteger(), maxInFlight = new AtomicInteger();
            CountDownLatch gate = new CountDownLatch(1);
            AtomicLong c2 = new AtomicLong(5_000_000);
            ArtFetcher.Transport t = (u, max) -> {
                seen.add(u);
                calls.incrementAndGet();
                int n = inFlight.incrementAndGet();
                maxInFlight.accumulateAndGet(n, Math::max);
                try {
                    if (u.getHost().equals("assets.tcgdex.net")) gate.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    inFlight.decrementAndGet();
                }
                return new ArtFetcher.Response(200, PNG_MAGIC, u);
            };
            ArtFetcher f = new ArtFetcher(HOSTS, t, rec, c2::get, "MasterBall art test");
            try {
                for (int i = 0; i < 5; i++)
                    f.enqueue("cards", "r", "tp" + i, List.of(URI.create("https://tcgplayer-cdn.tcgplayer.com/product/" + i + "_in_1000x1000.jpg")), false);
                Thread.sleep(1200);
                check(calls.get() == 1, "token bucket: one request until the clock moves (got " + calls.get() + ")");
                for (int step = 0; step < 10 && rec.done.size() < 5; step++) {
                    c2.addAndGet(1000);
                    waitFor(() -> false, 1100);
                }
                check(rec.done.size() == 5, "all rate-limited jobs done after the clock moved (" + rec.done.size() + ")");
                for (int i = 0; i < 6; i++)
                    f.enqueue("cards", "r", "td" + i, List.of(URI.create("https://assets.tcgdex.net/en/x/" + i + "/high.jpg")), false);
                c2.addAndGet(10_000);
                waitFor(() -> false, 1000);
                c2.addAndGet(10_000);
                waitFor(() -> false, 1000);
                check(maxInFlight.get() <= ArtFetcher.MAX_IN_FLIGHT_PER_HOST && maxInFlight.get() >= 1,
                        "at most 2 in flight per host (max " + maxInFlight.get() + ")");
                gate.countDown();
                for (int step = 0; step < 10 && rec.done.size() < 11; step++) {
                    c2.addAndGet(2000);
                    waitFor(() -> false, 600);
                }
                check(rec.done.size() == 11, "in-flight jobs finished (" + rec.done.size() + ")");
            } finally {
                gate.countDown();
                f.shutdown();
            }
            notes.add("limits ok");
        }

        // ---- 5. 429 cooldowns -> host down -> temporary failure
        {
            Rec rec = new Rec();
            AtomicInteger calls = new AtomicInteger();
            AtomicLong c3 = new AtomicLong(9_000_000);
            ArtFetcher.Transport t = (u, max) -> {
                seen.add(u);
                calls.incrementAndGet();
                return new ArtFetcher.Response(429, new byte[0], u);
            };
            ArtFetcher f = new ArtFetcher(HOSTS, t, rec, c3::get, "MasterBall art test");
            try {
                f.enqueue("cards", "q", "x", List.of(URI.create("https://images.pokemontcg.io/q/1_hires.png")), true);
                for (int step = 0; step < 6 && !rec.done.containsKey("x"); step++) {
                    waitFor(() -> false, 1100);
                    c3.addAndGet(ArtFetcher.COOLDOWN_MAX_MS + 1000);
                }
                waitFor(() -> rec.done.containsKey("x"), 3000);
                check(f.hostDown("images.pokemontcg.io"), "3 cooldowns in a row = host down (" + calls.get() + " calls)");
                check(calls.get() == 3, "exactly 3 requests before the host went down (" + calls.get() + ")");
                check("temp".equals(rec.done.get("x")), "job on a down host = temporary failure: " + rec.done.get("x"));
            } finally {
                f.shutdown();
            }
            notes.add("cooldown ok");
        }

        // ---- 6. offline: unreachable hosts, nothing blocks, nothing stored
        {
            Rec rec = new Rec();
            ArtFetcher.Transport t = (u, max) -> {
                seen.add(u);
                throw new ConnectException("unreachable (selftest)");
            };
            AtomicLong c4 = new AtomicLong(20_000_000);
            ArtFetcher f = new ArtFetcher(HOSTS, t, rec, c4::get, "MasterBall art test");
            try {
                long t0 = System.nanoTime();
                for (int i = 0; i < 200; i++)
                    f.enqueue("cards", "o", "k" + i, List.of(URI.create("https://assets.tcgdex.net/o/" + i + ".jpg"),
                            URI.create("https://images.pokemontcg.io/o/" + i + ".png"), URI.create("https://tcgplayer-cdn.tcgplayer.com/product/" + i + ".jpg")), i == 0);
                long ms = (System.nanoTime() - t0) / 1_000_000;
                check(ms < 500, "200 requests queued in " + ms + " ms (must not block)");
                check(waitFor(f::offline, 8000), "3 unreachable hosts = offline");
                check(rec.stored.isEmpty(), "nothing stored while offline");
                check(f.busy() && rec.done.isEmpty(), "work stays queued (in memory) while offline");
                check("offline".equals(f.pauseReason()), "pause reason offline");
            } finally {
                f.shutdown();
            }
            notes.add("offline ok");
        }
        for (URI u : seen) check(ArtFetcher.allowed(HOSTS, u), "only allowlisted URLs reach the transport: " + u);

        // ---- 7. cache cap eviction
        Path dir = Files.createTempDirectory("masterball-art-selftest");
        try {
            AtomicLong cc = new AtomicLong(100_000);
            ArtCache c1 = new ArtCache(dir, cc::get);
            c1.load("v1");
            byte[] blob = new byte[100 * 1024];
            // art: shaped like a PNG (signature + IEND at the end), or the startup scan deletes it as truncated
            System.arraycopy(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}, 0, blob, 0, 8);
            System.arraycopy(new byte[]{'I', 'E', 'N', 'D'}, 0, blob, blob.length - 8, 4);
            String[] sets = {"seta", "setb", "setc"};
            for (int i = 0; i < 3; i++) {
                cc.set(100_000L * (i + 1));
                for (int k = 0; k < 2; k++) c1.write("cards", sets[i], "c" + k + ".png", tmp -> Files.write(tmp, blob));
            }
            c1.save();
            check(c1.has("cards", "setb", "c1.png") && c1.count("cards", "setb") == 2, "written files listed");
            check(c1.totalBytes() == 6L * blob.length, "bytes counted: " + c1.totalBytes());
            boolean refused = false;
            try {
                c1.write("cards", "..", "x.png", tmp -> Files.write(tmp, blob));
            } catch (IOException e) {
                refused = true;
            }
            check(refused && c1.file("cards", "a", "../x.png") == null && c1.file("../cards", "a", "x.png") == null, "unsafe names refused");
            check(c1.evict(2L * blob.length).isEmpty(), "sets used this session are never evicted");
            // next session: setc viewed again, cap = 2 images
            cc.set(10_000_000);
            ArtCache c2 = new ArtCache(dir, cc::get);
            c2.load("v1");
            Path cut = dir.resolve("cards").resolve("setc").resolve("cut.png");
            Files.write(cut, new byte[0]); // art: an empty file left by a crash
            c2.scanAll();
            check(!Files.exists(cut), "empty / truncated PNGs are deleted by the startup scan");
            c2.touch("setc");
            check(c2.totalBytes() == 6L * blob.length, "bytes rescanned: " + c2.totalBytes());
            List<String> gone = c2.evict(2L * blob.length + 10);
            check(gone.equals(List.of("seta", "setb")), "evicts least recently used first: " + gone);
            check(!Files.exists(dir.resolve("cards").resolve("seta")) && Files.exists(dir.resolve("cards").resolve("setc").resolve("c0.png")), "files removed / kept");
            check(c2.evict(0).isEmpty(), "cap 0 = no cap");
            check(!ArtCache.nearCap(5000, 0) && !ArtCache.nearCap(899, 1000) && ArtCache.nearCap(900, 1000) && ArtCache.nearCap(2000, 1000), "whole sets are not fetched when the cache is almost full");
            c2.dead("setc", "c9", "https://assets.tcgdex.net/x.jpg");
            check(c2.isDead("setc", "c9", "https://assets.tcgdex.net/x.jpg"), "dead URL recorded");
            c2.save();
            ArtCache c3 = new ArtCache(dir, cc::get);
            c3.load("v2");
            check(!c3.isDead("setc", "c9", "https://assets.tcgdex.net/x.jpg"), "a new URL list version forgets dead URLs");
            notes.add("cache ok");
        } finally {
            try (var walk = Files.walk(dir)) {
                List<Path> all = new ArrayList<>(walk.toList());
                Collections.reverse(all);
                for (Path p : all) Files.deleteIfExists(p);
            } catch (IOException ignored) {}
        }
        return String.join(", ", notes) + " (" + seen.size() + " fake requests, all allowlisted)";
    }
}
