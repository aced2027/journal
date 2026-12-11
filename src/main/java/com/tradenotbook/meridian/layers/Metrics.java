package com.tradenotbook.meridian.layers;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * LAYER 12 (metrics half) — port of src/lib/layers/metrics.ts.
 * Request counters, error rate and latency percentiles (p50/p95) per
 * route, plus process uptime. Single-node in-memory store.
 */
@Component
public class Metrics {

    private static final int MAX_LATENCIES = 200;

    private static final class RouteStat {
        long count;
        long errors;
        final List<Long> latencies = new ArrayList<>();
        double totalMs;
        long lastMs;
        long lastAt;
    }

    private final long startedAt = System.currentTimeMillis();
    private final AtomicLong inFlight = new AtomicLong();
    private final AtomicLong total429 = new AtomicLong();
    private final Map<String, RouteStat> routes = new ConcurrentHashMap<>();

    public void beginRequest() {
        inFlight.incrementAndGet();
    }

    public void endRequest(String route, int status, long latencyMs) {
        inFlight.decrementAndGet();
        if (status == 429) total429.incrementAndGet();
        RouteStat r = routes.computeIfAbsent(route, k -> new RouteStat());
        synchronized (r) {
            r.count++;
            r.totalMs += latencyMs;
            r.lastMs = latencyMs;
            r.lastAt = System.currentTimeMillis();
            if (status >= 500 || status == 429) r.errors++;
            r.latencies.add(latencyMs);
            if (r.latencies.size() > MAX_LATENCIES) r.latencies.remove(0);
        }
    }

    private static long percentile(List<Long> sorted, int p) {
        if (sorted.isEmpty()) return 0;
        int idx = Math.min(sorted.size() - 1, (int) Math.floor((p / 100.0) * sorted.size()));
        return Math.round(sorted.get(idx));
    }

    public long uptimeSec() {
        return (System.currentTimeMillis() - startedAt) / 1000;
    }

    public String startedAtIso() {
        return java.time.Instant.ofEpochMilli(startedAt).toString();
    }

    public List<Map<String, Object>> routeMetrics() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, RouteStat> e : routes.entrySet()) {
            RouteStat r = e.getValue();
            synchronized (r) {
                List<Long> sorted = new ArrayList<>(r.latencies);
                sorted.sort(Comparator.naturalOrder());
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("route", e.getKey());
                m.put("count", r.count);
                m.put("errors", r.errors);
                m.put("p50Ms", percentile(sorted, 50));
                m.put("p95Ms", percentile(sorted, 95));
                m.put("avgMs", r.count > 0 ? Math.round(r.totalMs / r.count) : 0);
                m.put("lastMs", r.lastMs);
                m.put("lastAt", r.lastAt > 0 ? java.time.Instant.ofEpochMilli(r.lastAt).toString() : null);
                out.add(m);
            }
        }
        out.sort((a, b) -> Long.compare((long) b.get("count"), (long) a.get("count")));
        return out;
    }

    public Map<String, Object> overallMetrics() {
        long total = 0, errors = 0;
        List<Long> all = new ArrayList<>();
        for (RouteStat r : routes.values()) {
            synchronized (r) {
                total += r.count;
                errors += r.errors;
                all.addAll(r.latencies);
            }
        }
        all.sort(Comparator.naturalOrder());
        long p50 = all.isEmpty() ? 0 : percentile(all, 50);
        long p95 = all.isEmpty() ? 0 : percentile(all, 95);
        Map<String, Object> latency = new LinkedHashMap<>();
        latency.put("p50Ms", p50);
        latency.put("p95Ms", p95);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("errors", errors);
        out.put("errorRate", total > 0 ? Math.round((errors / (double) total) * 10000.0) / 10000.0 : 0);
        out.put("inFlight", inFlight.get());
        out.put("latency", latency);
        out.put("total429", total429.get());
        return out;
    }
}
