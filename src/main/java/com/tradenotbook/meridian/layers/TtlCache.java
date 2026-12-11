package com.tradenotbook.meridian.layers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LAYER 10 — Caching (port of src/lib/layers/cache.ts).
 *
 * TTL cache with hit/miss stats and `peekStale` for Layer 13 graceful
 * degradation (serve the last good answer with a stale flag when the
 * provider is down). In-memory single-node store.
 */
public class TtlCache<T> {

    private record Entry(Object value, long expiresAt, long storedAt) {
    }

    private static final class CacheState {
        final String name;
        final Map<String, Entry> entries = new ConcurrentHashMap<>();
        long hits;
        long misses;
        long staleServes;
        long maxTtlMs;

        CacheState(String name, long maxTtlMs) {
            this.name = name;
            this.maxTtlMs = maxTtlMs;
        }
    }

    private static final Map<String, CacheState> REGISTRY = new ConcurrentHashMap<>();

    private final CacheState state;
    private final long ttlMs;

    public TtlCache(String name, long ttlMs) {
        if (ttlMs <= 0) throw new IllegalArgumentException("TtlCache(" + name + "): ttlMs must be positive");
        this.ttlMs = ttlMs;
        this.state = REGISTRY.computeIfAbsent(name, k -> new CacheState(name, ttlMs));
    }

    public record Hit<T2>(boolean hit, T2 value) {
    }

    @SuppressWarnings("unchecked")
    public Hit<T> get(String key) {
        Entry e = state.entries.get(key);
        if (e != null && e.expiresAt() > System.currentTimeMillis()) {
            state.hits++;
            return new Hit<>(true, (T) e.value());
        }
        state.misses++;
        return new Hit<>(false, null);
    }

    public void set(String key, T value) {
        long now = System.currentTimeMillis();
        state.entries.put(key, new Entry(value, now + ttlMs, now));
        sweep();
    }

    /** L13 graceful degradation: most recently stored value even if expired. */
    @SuppressWarnings("unchecked")
    public Stale<T> peekStale() {
        Entry newest = null;
        for (Entry e : state.entries.values()) {
            if (newest == null || e.storedAt() > newest.storedAt()) newest = e;
        }
        if (newest == null) return null;
        state.staleServes++;
        return new Stale<>((T) newest.value(), System.currentTimeMillis() - newest.storedAt());
    }

    public record Stale<T3>(T3 value, long ageMs) {
    }

    public void delete(String key) {
        state.entries.remove(key);
    }

    public void clear() {
        state.entries.clear();
    }

    private void sweep() {
        if (state.entries.size() < 200) return;
        long now = System.currentTimeMillis();
        state.entries.entrySet().removeIf(e -> e.getValue().expiresAt() < now);
    }

    public static List<Map<String, Object>> cacheStats() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CacheState c : REGISTRY.values()) {
            long total = c.hits + c.misses;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.name);
            m.put("hits", c.hits);
            m.put("misses", c.misses);
            m.put("hitRate", total > 0 ? Math.round((c.hits / (double) total) * 1000.0) / 1000.0 : 0);
            m.put("entries", c.entries.size());
            m.put("staleServes", c.staleServes);
            out.add(m);
        }
        return out;
    }

    /** Versioned cache key helper — bump the version to invalidate everything at once. */
    public static String versionedKey(String version, String... parts) {
        return version + ":" + String.join("|", parts);
    }
}
