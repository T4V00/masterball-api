package dev.masterball.api.client.images;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * art: the download engine of the official art (2.0 art contract, section 3.3). Pure Java on purpose (java.net.http only,
 * no Minecraft class), so the selftest can drive it with a fake {@link Transport} on a dedicated server.
 * <ul>
 *   <li>one daemon dispatcher thread and {@value #WORKERS} daemon download threads named "MasterBall art #n"; nothing runs on
 *       the render or server threads. {@link #enqueue} and {@link #submit} only touch in-memory queues;</li>
 *   <li>two queues (high = an image on screen now, low = the rest of its set), each deduplicated by kind/set/key;</li>
 *   <li>per host: a token bucket ({@link #rateOf}) and at most {@value #MAX_IN_FLIGHT_PER_HOST} requests in flight;</li>
 *   <li>404/403/410/400 = that URL is dead (the {@link Handler} records it) and the next URL of the list is tried;
 *       429/5xx/timeouts/stalled bodies = host cooldown of 60 s, doubling up to 15 min (failures of one burst count once);
 *       3 cooldowns in a row = host down for 15 min, then one probation request (art: reset by "Download now");
 *       connect failures on 3 different hosts = offline, everything pauses for {@link #OFFLINE_PAUSE_MS};</li>
 *   <li>only https URLs on the allowlist are ever requested, redirects are followed by hand and checked the same way,
 *       a response is limited to {@link #MAX_BYTES} (Content-Length and while streaming).</li>
 * </ul>
 * Requests carry only a generic User-Agent and {@code Accept: image/*}: no cookie, referer or user data.
 */
public final class ArtFetcher {
    public static final int WORKERS = 4, MAX_IN_FLIGHT_PER_HOST = 2, MAX_ATTEMPTS = 8, MAX_REDIRECTS = 4;
    public static final long MAX_BYTES = 8L << 20;
    public static final long OFFLINE_PAUSE_MS = 120_000, COOLDOWN_MS = 60_000, COOLDOWN_MAX_MS = 15 * 60_000, CONNECT_COOLDOWN_MS = 30_000;
    /** art: Response status of a redirect that left the allowlist (never requested). */
    public static final int REDIRECT_BLOCKED = -2;
    /** art: jobs looked at per queue in one dispatch pass (keeps a pass cheap with ~30k queued images). */
    private static final int SCAN = 256;

    public enum Format { PNG, JPEG, WEBP, UNKNOWN }

    /** art: image format from the magic bytes (never from the URL extension). */
    public static Format sniff(byte[] d) {
        if (d == null || d.length < 12) return Format.UNKNOWN;
        if ((d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return Format.PNG;
        if ((d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return Format.JPEG;
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P')
            return Format.WEBP;
        return Format.UNKNOWN;
    }

    /** art: requests per second allowed per host (contract 3.3). */
    public static double rateOf(String host) {
        return switch (host) {
            case "assets.tcgdex.net" -> 6;
            case "images.pokemontcg.io" -> 4;
            case "limitlesstcg.nyc3.cdn.digitaloceanspaces.com" -> 3;
            default -> 2; // tcgplayer-cdn, raw.githubusercontent.com, s3.limitlesstcg.com and anything else
        };
    }

    public record Response(int status, byte[] body, URI uri) {}

    /** art: one GET. Throws {@link TooLargeException} past maxBytes. */
    public interface Transport {
        Response get(URI uri, long maxBytes) throws IOException;
    }

    public static final class TooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        public TooLargeException(String what) { super(what); }
    }

    /**
     * art: thrown by {@link Handler#store} when the image was fine but could not be written locally (disk full, file locked
     * by an antivirus, permissions). The URL is not marked used up, the job ends as a temporary failure (nothing persistent
     * is recorded) and dispatching pauses for {@link #LOCAL_PAUSE_MS}.
     */
    public static final class LocalFailure extends Exception {
        private static final long serialVersionUID = 1L;

        public LocalFailure(String what, Throwable cause) { super(what, cause); }
    }

    /** art: pause after a local write failure. */
    public static final long LOCAL_PAUSE_MS = 120_000;

    /** art: what to do with the bytes; all calls come from the art threads. */
    public interface Handler {
        /** true = do not try this URL (recorded dead, or a format this client cannot decode). */
        boolean skip(Job job, URI url);

        /** Decode + write. false (or an exception) = the bytes were unusable: the next URL is tried. */
        boolean store(Job job, URI url, byte[] data) throws Exception;

        /** 404/403/410/400: remember the URL as dead. */
        void dead(Job job, URI url);

        /** The job ended: ok, or failed (temporary = only network trouble, try again later this session). */
        void done(Job job, boolean ok, boolean temporary);
    }

    /** art: one image of one set ({@code kind} = cards / packs / products, {@code key} = leaf or product key). */
    public static final class Job {
        public final String kind, set, key, id;
        public final List<URI> urls;
        boolean high, running;
        /** art: ended by a local write failure (temporary, whatever URLs are left). */
        boolean local;
        int attempts;
        final Set<URI> exhausted = new HashSet<>();

        Job(String kind, String set, String key, List<URI> urls, boolean high) {
            this.kind = kind;
            this.set = set;
            this.key = key;
            this.id = kind + "/" + set + "/" + key;
            this.urls = urls;
            this.high = high;
        }
    }

    static final class Host {
        final String name;
        final double rate;
        double tokens;
        long last;
        int inFlight, streak;
        long cooldownUntil;
        boolean down;

        Host(String name, long now) {
            this.name = name;
            this.rate = rateOf(name);
            this.tokens = 1;
            this.last = now;
        }

        /** art: down = 3 cooldowns in a row; it lasts COOLDOWN_MAX_MS, then the host gets one probation request. */
        boolean downNow(long now) {
            return down && now < cooldownUntil;
        }

        boolean ready(long now) {
            if (now < cooldownUntil || inFlight >= MAX_IN_FLIGHT_PER_HOST) return false;
            tokens = Math.min(Math.max(1, rate), tokens + (now - last) * rate / 1000.0);
            last = now;
            return tokens >= 1;
        }

        long waitMs(long now) {
            if (now < cooldownUntil) return cooldownUntil - now;
            return tokens >= 1 ? 50 : (long) Math.ceil((1 - tokens) * 1000 / rate);
        }
    }

    private record Pick(Job job, URI url, Host host) {}

    private final Set<String> allowedHosts;
    private final Transport transport;
    private final Handler handler;
    private final LongSupplier clock;
    private final String threadPrefix;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    /** id -> job, in queue order; a job is in exactly one of them while waiting, in none while it runs. */
    private final LinkedHashMap<String, Job> high = new LinkedHashMap<>(), low = new LinkedHashMap<>();
    /** id -> job for every job not finished (queued or running). */
    private final Map<String, Job> active = new HashMap<>();
    private final Map<String, Host> hosts = new HashMap<>();
    private final Map<String, int[]> perSet = new HashMap<>(); // set -> {pending, inFlight}
    private final Set<String> connectFailHosts = new HashSet<>();
    private final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private int freeWorkers = WORKERS;
    private long pausedUntil, offlineUntil;
    private volatile String pauseReason = "";
    private int batchTotal, batchDone;
    private volatile String currentSet = "";
    private final AtomicInteger stored = new AtomicInteger(), failed = new AtomicInteger();
    private Thread dispatcher;
    private ExecutorService pool;
    private volatile boolean stopped;

    public ArtFetcher(Set<String> allowedHosts, Transport transport, Handler handler, LongSupplier clock, String threadPrefix) {
        this.allowedHosts = Set.copyOf(allowedHosts);
        this.transport = transport;
        this.handler = handler;
        this.clock = clock;
        this.threadPrefix = threadPrefix;
    }

    /** art: https + a host of the allowlist, nothing else (no user info, no explicit port other than 443). */
    public static boolean allowed(Set<String> allowedHosts, URI u) {
        if (u == null || !"https".equalsIgnoreCase(u.getScheme()) || u.getRawUserInfo() != null) return false;
        if (u.getPort() != -1 && u.getPort() != 443) return false;
        String h = u.getHost();
        return h != null && allowedHosts.contains(h.toLowerCase(Locale.ROOT));
    }

    public boolean allowed(URI u) {
        return allowed(allowedHosts, u);
    }

    // ------------------------------------------------------------------ queue (any thread, never blocks for long)

    /**
     * art: queue one image. URLs off the allowlist are dropped first; false if none is left (nothing queued). Already
     * queued: a high request promotes it. O(1).
     */
    public boolean enqueue(String kind, String set, String key, List<URI> urls, boolean highPriority) {
        List<URI> ok = new ArrayList<>(urls.size());
        for (URI u : urls) if (allowed(u)) ok.add(u);
        if (ok.isEmpty()) return false;
        lock.lock();
        try {
            if (stopped) return false;
            String id = kind + "/" + set + "/" + key;
            Job j = active.get(id);
            if (j != null) {
                if (highPriority && !j.high && !j.running && low.remove(id) != null) {
                    j.high = true;
                    high.put(id, j);
                    wake.signal();
                }
                return true;
            }
            if (active.isEmpty()) {
                batchTotal = 0;
                batchDone = 0;
            }
            j = new Job(kind, set, key, List.copyOf(ok), highPriority);
            active.put(id, j);
            (highPriority ? high : low).put(id, j);
            perSet.computeIfAbsent(set, s -> new int[2])[0]++;
            batchTotal++;
            ensureStarted();
            wake.signal();
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** art: run a small task on the dispatcher thread (set planning, index saves). O(1). */
    public void submit(Runnable task) {
        tasks.add(task);
        lock.lock();
        try {
            if (stopped) return;
            ensureStarted();
            wake.signal();
        } finally {
            lock.unlock();
        }
    }

    /** art: drop the queued (not running) jobs of a set; null = every set. */
    public void cancel(String set) {
        List<Job> dropped = new ArrayList<>();
        lock.lock();
        try {
            for (LinkedHashMap<String, Job> q : List.of(high, low)) {
                Iterator<Job> it = q.values().iterator();
                while (it.hasNext()) {
                    Job j = it.next();
                    if (set == null || j.set.equals(set)) {
                        it.remove();
                        dropped.add(j);
                    }
                }
            }
            for (Job j : dropped) forget(j);
        } finally {
            lock.unlock();
        }
    }

    /** art: pause dispatching for ms (disk full...). */
    public void pause(String reason, long ms) {
        lock.lock();
        try {
            pausedUntil = Math.max(pausedUntil, clock.getAsLong() + ms);
            pauseReason = reason;
        } finally {
            lock.unlock();
        }
    }

    public void resume() {
        lock.lock();
        try {
            pausedUntil = 0;
            offlineUntil = 0;
            pauseReason = "";
            resetHosts(); // art: a host marked down earlier gets another chance (the lock is reentrant)
            wake.signal();
        } finally {
            lock.unlock();
        }
    }

    /** art: stop the threads (selftests; the game never stops them, they are daemons). */
    public void shutdown() {
        lock.lock();
        try {
            stopped = true;
            wake.signalAll();
        } finally {
            lock.unlock();
        }
        if (pool != null) pool.shutdownNow();
        if (dispatcher != null) dispatcher.interrupt();
    }

    // ------------------------------------------------------------------ status (any thread)

    public boolean busy() {
        lock.lock();
        try {
            return !active.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    public float progress() {
        lock.lock();
        try {
            return batchTotal <= 0 ? 0 : Math.min(1f, batchDone / (float) batchTotal);
        } finally {
            lock.unlock();
        }
    }

    public int[] batch() {
        lock.lock();
        try {
            return new int[]{batchDone, batchTotal};
        } finally {
            lock.unlock();
        }
    }

    /** {pending (queued + running), running} of a set. */
    public int[] setCounts(String set) {
        lock.lock();
        try {
            int[] c = perSet.get(set);
            return c == null ? new int[2] : c.clone();
        } finally {
            lock.unlock();
        }
    }

    /** 1.2.0: {pending (queued + running), running} summed over every set (the art screen's overall bar). */
    public int[] totalCounts() {
        lock.lock();
        try {
            int pending = 0, running = 0;
            for (int[] c : perSet.values()) {
                pending += Math.max(0, c[0]);
                running += Math.max(0, c[1]);
            }
            return new int[]{pending, running};
        } finally {
            lock.unlock();
        }
    }

    public boolean offline() {
        lock.lock();
        try {
            return clock.getAsLong() < offlineUntil;
        } finally {
            lock.unlock();
        }
    }

    public String pauseReason() {
        lock.lock();
        try {
            return clock.getAsLong() < pausedUntil ? pauseReason : "";
        } finally {
            lock.unlock();
        }
    }

    public String currentSet() {
        return currentSet;
    }

    public boolean hostDown(String host) {
        lock.lock();
        try {
            Host h = hosts.get(host);
            return h != null && h.down;
        } finally {
            lock.unlock();
        }
    }

    public int storedCount() { return stored.get(); }

    public int failedCount() { return failed.get(); }

    // ------------------------------------------------------------------ threads

    private void ensureStarted() {
        if (dispatcher != null) return;
        AtomicInteger n = new AtomicInteger(1);
        pool = Executors.newFixedThreadPool(WORKERS, r -> {
            Thread t = new Thread(r, threadPrefix + " #" + n.getAndIncrement());
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        });
        dispatcher = new Thread(this::loop, threadPrefix + " dispatcher");
        dispatcher.setDaemon(true);
        dispatcher.start();
    }

    private void loop() {
        while (!stopped) {
            Runnable t;
            while ((t = tasks.poll()) != null) {
                try {
                    t.run();
                } catch (Throwable e) {
                    org.slf4j.LoggerFactory.getLogger("MasterBall Traders API").warn("Official art task failed", e);
                }
            }
            Pick pick = null;
            List<Job> finished = new ArrayList<>();
            lock.lock();
            try {
                long now = clock.getAsLong();
                long waitMs = 1000;
                if (freeWorkers > 0 && now >= pausedUntil && (!high.isEmpty() || !low.isEmpty())) {
                    long[] hint = {1000};
                    pick = pick(high, now, finished, hint);
                    if (pick == null) pick = pick(low, now, finished, hint);
                    waitMs = Math.max(10, Math.min(1000, hint[0]));
                } else if (now < pausedUntil) {
                    waitMs = Math.max(10, Math.min(1000, pausedUntil - now));
                }
                if (pick != null) {
                    freeWorkers--;
                    pick.host().inFlight++;
                    pick.host().tokens -= 1;
                    pick.job().running = true;
                    perSet.computeIfAbsent(pick.job().set, s -> new int[2])[1]++;
                    currentSet = pick.job().set;
                } else if (finished.isEmpty() && tasks.isEmpty()) {
                    try {
                        wake.await(waitMs, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        if (stopped) return;
                    }
                }
            } finally {
                lock.unlock();
            }
            for (Job j : finished) end(j, false, true);
            if (pick != null) {
                Pick p = pick;
                try {
                    pool.execute(() -> work(p));
                } catch (Exception e) {
                    if (stopped) return;
                    after(p, false, false);
                }
            }
        }
    }

    /**
     * Under the lock: the first job of {@code q} with a usable URL on a ready host (removed from the queue). Jobs
     * without any usable URL left are removed into {@code finished}. hint[0] = ms until a waiting host may be ready.
     */
    private Pick pick(LinkedHashMap<String, Job> q, long now, List<Job> finished, long[] hint) {
        int scanned = 0;
        Iterator<Job> it = q.values().iterator();
        while (it.hasNext() && scanned++ < SCAN) {
            Job j = it.next();
            boolean candidate = false;
            for (URI u : j.urls) {
                if (j.exhausted.contains(u)) continue;
                boolean skip;
                try {
                    skip = handler.skip(j, u);
                } catch (RuntimeException e) {
                    skip = true;
                }
                if (skip) {
                    j.exhausted.add(u);
                    continue;
                }
                Host h = host(u, now);
                if (h.downNow(now)) continue;
                candidate = true;
                if (h.ready(now)) {
                    it.remove();
                    return new Pick(j, u, h);
                }
                hint[0] = Math.min(hint[0], h.waitMs(now));
            }
            if (!candidate) {
                it.remove();
                finished.add(j);
            }
        }
        return null;
    }

    private Host host(URI u, long now) {
        String name = u.getHost().toLowerCase(Locale.ROOT);
        return hosts.computeIfAbsent(name, n -> new Host(n, now));
    }

    private void work(Pick p) {
        Job j = p.job();
        URI u = p.url();
        boolean ok = false;
        boolean retry = false; // same URL later (host trouble)
        try {
            Response r = transport.get(u, MAX_BYTES);
            int st = r.status();
            if (st >= 200 && st < 300) {
                hostOk(p.host());
                if (r.uri() != null && !allowed(r.uri())) {
                    j.exhausted.add(u);
                } else {
                    boolean s;
                    try {
                        s = handler.store(j, u, r.body());
                    } catch (LocalFailure e) {
                        // art: the bytes were fine, the disk was not: keep the URL, end the job as temporary, pause
                        j.local = true;
                        pause("disk", LOCAL_PAUSE_MS);
                        after(p, false, false);
                        return;
                    } catch (Throwable e) {
                        s = false;
                    }
                    if (s) ok = true;
                    else j.exhausted.add(u);
                }
            } else if (st == 404 || st == 403 || st == 410 || st == 400) {
                hostOk(p.host());
                j.exhausted.add(u);
                try {
                    handler.dead(j, u);
                } catch (RuntimeException ignored) {}
            } else if (st == 429 || st >= 500) {
                cooldown(p.host());
                retry = true;
            } else {
                j.exhausted.add(u); // other 3xx/4xx, or REDIRECT_BLOCKED
            }
        } catch (TooLargeException e) {
            j.exhausted.add(u);
        } catch (IOException | RuntimeException e) {
            if (stopped) return;
            if (connectFailure(e)) connectFailed(p.host());
            else cooldown(p.host()); // timeouts, resets, TLS trouble
            retry = true;
        }
        after(p, ok, retry);
    }

    /** art: could the host not be reached at all (DNS, refused, connect timeout)? java.net.http wraps these, so look at the causes. */
    static boolean connectFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ConnectException || t instanceof UnknownHostException || t instanceof HttpConnectTimeoutException
                    || t instanceof UnresolvedAddressException || t instanceof java.net.NoRouteToHostException)
                return true;
        }
        return false;
    }

    private void after(Pick p, boolean ok, boolean retry) {
        Job j = p.job();
        boolean finish = false, temporary = false;
        lock.lock();
        try {
            p.host().inFlight = Math.max(0, p.host().inFlight - 1);
            freeWorkers++;
            j.running = false;
            int[] c = perSet.get(j.set);
            if (c != null) c[1] = Math.max(0, c[1] - 1);
            if (ok) {
                finish = true;
            } else if (j.local) {
                finish = true;
                temporary = true;
            } else {
                if (retry) j.attempts++;
                if (j.attempts >= MAX_ATTEMPTS) {
                    finish = true;
                    temporary = true;
                } else if (!stopped) {
                    (j.high ? high : low).put(j.id, j); // back at the end of its queue; pick() tries the next URL
                }
            }
            wake.signal();
        } finally {
            lock.unlock();
        }
        if (finish) end(j, ok, temporary);
    }

    /** A job ended: bookkeeping under the lock, then the handler outside it. */
    private void end(Job j, boolean ok, boolean temporary) {
        boolean networkOnly = temporary;
        lock.lock();
        try {
            forget(j);
            batchDone++;
            // finished from pick() with nothing usable: "temporary" only if some URL was left on a host that is down
            if (!ok && temporary && j.attempts < MAX_ATTEMPTS && !j.local) {
                networkOnly = false;
                for (URI u : j.urls) if (!j.exhausted.contains(u)) networkOnly = true;
            }
        } finally {
            lock.unlock();
        }
        if (ok) stored.incrementAndGet();
        else failed.incrementAndGet();
        try {
            handler.done(j, ok, networkOnly);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger("MasterBall Traders API").warn("Official art handler failed", e);
        }
    }

    /** Under the lock. */
    private void forget(Job j) {
        if (active.remove(j.id) == null) return;
        int[] c = perSet.get(j.set);
        if (c != null && --c[0] <= 0 && c[1] <= 0) perSet.remove(j.set);
    }

    private void hostOk(Host h) {
        lock.lock();
        try {
            h.streak = 0;
            h.down = false; // art: a probation request after the down window succeeded
            connectFailHosts.clear();
        } finally {
            lock.unlock();
        }
    }

    private void cooldown(Host h) {
        lock.lock();
        try {
            long now = clock.getAsLong();
            // art: the other request in flight to this host failed in the same burst: one cooldown, not two
            if (now < h.cooldownUntil) return;
            h.streak++;
            if (h.streak >= 3) {
                // art: "down" no longer lasts the whole session: a long cooldown, then one probation request
                h.down = true;
                h.cooldownUntil = now + COOLDOWN_MAX_MS;
            } else {
                h.cooldownUntil = now + Math.min(COOLDOWN_MAX_MS, COOLDOWN_MS << Math.min(10, h.streak - 1));
            }
        } finally {
            lock.unlock();
        }
    }

    /** art: forget every host cooldown / down state ("Download now", consent turned on again). */
    public void resetHosts() {
        lock.lock();
        try {
            for (Host h : hosts.values()) {
                h.down = false;
                h.streak = 0;
                h.cooldownUntil = 0;
            }
            connectFailHosts.clear();
            wake.signal();
        } finally {
            lock.unlock();
        }
    }

    private void connectFailed(Host h) {
        lock.lock();
        try {
            long now = clock.getAsLong();
            h.cooldownUntil = Math.max(h.cooldownUntil, now + CONNECT_COOLDOWN_MS);
            connectFailHosts.add(h.name);
            if (connectFailHosts.size() >= 3) {
                offlineUntil = now + OFFLINE_PAUSE_MS;
                pausedUntil = Math.max(pausedUntil, offlineUntil);
                pauseReason = "offline";
                connectFailHosts.clear();
            }
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ the real transport

    /** art: a response body that sends no byte for this long is given up (counted like a timeout: host cooldown). */
    public static final long STALL_MS = 30_000;
    /** art: hard limit for one request, headers + body. */
    public static final long REQUEST_DEADLINE_MS = 120_000;

    /**
     * art: java.net.http GET: HTTP/2 when offered, connect timeout 10 s, request timeout 30 s, no cookie handler, redirects
     * followed by hand only within the allowlist, body limited to maxBytes.
     * The body is collected by a {@link LimitedBody} subscriber on the client's own threads, and the art thread waits for it
     * with a watchdog: no byte for {@link #STALL_MS} or more than {@link #REQUEST_DEADLINE_MS} in all cancels the exchange
     * and throws an {@link HttpTimeoutException}, so a stalled connection never holds a worker or its host slot.
     */
    public static Transport httpTransport(Set<String> allowedHosts, String userAgent) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        Set<String> allow = Set.copyOf(allowedHosts);
        return (uri, maxBytes) -> {
            URI cur = uri;
            for (int hop = 0; ; hop++) {
                if (!allowed(allow, cur)) return new Response(REDIRECT_BLOCKED, new byte[0], cur);
                HttpRequest req = HttpRequest.newBuilder(cur)
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", userAgent)
                        .header("Accept", "image/*")
                        .GET().build();
                AtomicLong progress = new AtomicLong(System.nanoTime());
                LimitedBody[] body = new LimitedBody[1];
                HttpResponse.BodyHandler<byte[]> bh = info -> {
                    int st = info.statusCode();
                    // only a 2xx body is read; anything else (redirects, errors) is cancelled at once
                    long len = info.headers().firstValueAsLong("content-length").orElse(-1);
                    LimitedBody b = new LimitedBody(maxBytes, progress, st < 200 || st >= 300, len);
                    body[0] = b;
                    return b;
                };
                HttpResponse<byte[]> r = await(client.sendAsync(req, bh), progress, body);
                int st = r.statusCode();
                if (st == 301 || st == 302 || st == 303 || st == 307 || st == 308) {
                    String loc = r.headers().firstValue("location").orElse(null);
                    if (loc == null || hop >= MAX_REDIRECTS) return new Response(st, new byte[0], cur);
                    cur = cur.resolve(loc);
                    continue;
                }
                if (st < 200 || st >= 300) return new Response(st, new byte[0], cur);
                byte[] data = r.body();
                return new Response(st, data == null ? new byte[0] : data, cur);
            }
        };
    }

    /** art: waits for the exchange on the art thread, with the stall / deadline watchdog. */
    private static HttpResponse<byte[]> await(CompletableFuture<HttpResponse<byte[]>> f, AtomicLong progress, LimitedBody[] body)
            throws IOException {
        long start = System.nanoTime();
        try {
            while (true) {
                try {
                    return f.get(1, TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    long now = System.nanoTime();
                    boolean stalled = now - progress.get() > TimeUnit.MILLISECONDS.toNanos(STALL_MS);
                    boolean late = now - start > TimeUnit.MILLISECONDS.toNanos(REQUEST_DEADLINE_MS);
                    if (stalled || late) {
                        abort(f, body);
                        throw new HttpTimeoutException(stalled ? "no data for " + STALL_MS / 1000 + " s" : "request over "
                                + REQUEST_DEADLINE_MS / 1000 + " s");
                    }
                }
            }
        } catch (InterruptedException e) {
            abort(f, body);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted");
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            for (Throwable t = c; t != null; t = t.getCause() == t ? null : t.getCause())
                if (t instanceof TooLargeException tl) throw tl;
            if (c instanceof IOException io) throw io;
            throw new IOException(c == null ? e : c);
        }
    }

    private static void abort(CompletableFuture<?> f, LimitedBody[] body) {
        LimitedBody b = body[0];
        if (b != null) b.cancel();
        f.cancel(true); // java.net.http cancels the exchange (JDK 16+)
    }

    /**
     * art: collects a body up to maxBytes (more = {@link TooLargeException} and the stream is cancelled), recording the
     * time of the last bytes for the watchdog. {@code discard}: cancels at once and returns no bytes.
     */
    static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final long max, expected;
        private final AtomicLong progress;
        private final boolean discard;
        private volatile Flow.Subscription sub;
        private ByteArrayOutputStream out;
        private long total;

        LimitedBody(long max, AtomicLong progress, boolean discard, long expected) {
            this.max = max;
            this.progress = progress;
            this.discard = discard;
            this.expected = expected;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            sub = s;
            progress.set(System.nanoTime());
            if (discard) {
                s.cancel();
                result.complete(new byte[0]);
            } else if (expected > max) {
                s.cancel();
                result.completeExceptionally(new TooLargeException(expected + " bytes"));
            } else {
                out = new ByteArrayOutputStream(expected > 0 ? (int) expected : 64 * 1024);
                s.request(Long.MAX_VALUE);
            }
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (result.isDone()) return;
            progress.set(System.nanoTime());
            for (ByteBuffer b : items) {
                int n = b.remaining();
                total += n;
                if (total > max) {
                    cancel();
                    result.completeExceptionally(new TooLargeException("> " + max + " bytes"));
                    return;
                }
                byte[] chunk = new byte[n];
                b.get(chunk);
                out.write(chunk, 0, n);
            }
        }

        @Override
        public void onError(Throwable t) {
            result.completeExceptionally(t);
        }

        @Override
        public void onComplete() {
            result.complete(out == null ? new byte[0] : out.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        void cancel() {
            Flow.Subscription s = sub;
            if (s != null) s.cancel();
            result.completeExceptionally(new HttpTimeoutException("cancelled"));
        }
    }
}
