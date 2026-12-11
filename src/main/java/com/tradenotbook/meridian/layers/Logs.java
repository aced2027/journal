package com.tradenotbook.meridian.layers;

import com.tradenotbook.meridian.support.Json;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LAYER 12 — Error Tracking & Logs (port of src/lib/layers/logger.ts).
 *
 * Structured JSON logging with a request id linking every entry of one
 * request, log levels, and a bounded in-memory ring buffer the System
 * Ops console can query. Sensitive fields are never logged — helpers
 * take lengths, not payloads.
 */
@Component
public class Logs {

    private static final int RING_SIZE = 500;
    private static final java.util.Map<String, Integer> LEVELS =
            Map.of("debug", 10, "info", 20, "warn", 30, "error", 40);

    public record Entry(long id, String ts, String level, String requestId, String route, String method,
                        Integer status, Long latencyMs, String ip, String message,
                        Map<String, Object> extra) {
    }

    private final ArrayDeque<Entry> ring = new ArrayDeque<>();
    private long nextId = 1;
    private volatile String minLevel = "info";

    public synchronized String newRequestId() {
        return (Long.toString(System.currentTimeMillis(), 36) + "-"
                + Long.toHexString(Double.doubleToLongBits(Math.random())).substring(0, 6)).toUpperCase(java.util.Locale.ROOT);
    }

    public synchronized void log(String level, String message, String requestId, String route, String method,
                                 Integer status, Long latencyMs, String ip, Map<String, Object> extra) {
        if (LEVELS.getOrDefault(level, 20) < LEVELS.getOrDefault(minLevel, 20)) return;
        Entry e = new Entry(nextId++, Instant.now().toString(), level,
                requestId == null ? "-" : requestId,
                route == null ? "-" : route,
                method == null ? "-" : method,
                status, latencyMs, ip, message, extra);
        ring.addLast(e);
        while (ring.size() > RING_SIZE) ring.removeFirst();

        // mirror to server console as one searchable JSON line
        String line = Json.write(toMap(e));
        if ("error".equals(level)) System.err.println(line);
        else if ("warn".equals(level)) System.err.println(line);
        else System.out.println(line);
    }

    public void log(String level, String message) {
        log(level, message, null, null, null, null, null, null, null);
    }

    private static Map<String, Object> toMap(Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("ts", e.ts());
        m.put("level", e.level());
        m.put("requestId", e.requestId());
        m.put("route", e.route());
        m.put("method", e.method());
        m.put("status", e.status());
        m.put("latencyMs", e.latencyMs());
        m.put("ip", e.ip());
        m.put("message", e.message());
        if (e.extra() != null) m.put("extra", e.extra());
        return m;
    }

    /** Redaction helper: log shapes/lengths of payloads instead of contents. */
    public static String shape(Object v) {
        if (v == null) return String.valueOf(v);
        if (v instanceof String s) return "str(" + s.length() + ")";
        if (v instanceof List<?> l) return "arr(" + l.size() + ")";
        if (v instanceof Map<?, ?> m) return "obj(" + m.size() + ")";
        return String.valueOf(v);
    }

    public synchronized List<Map<String, Object>> recentLogs(String level, int limit) {
        List<Entry> filtered = new ArrayList<>();
        for (Entry e : ring) {
            if (level == null || LEVELS.getOrDefault(e.level(), 20) >= LEVELS.get(level)) filtered.add(e);
        }
        int lim = Math.max(1, Math.min(limit <= 0 ? 100 : limit, RING_SIZE));
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = filtered.size() - 1, taken = 0; i >= 0 && taken < lim; i--, taken++) {
            out.add(toMap(filtered.get(i)));
        }
        return out;
    }
}
