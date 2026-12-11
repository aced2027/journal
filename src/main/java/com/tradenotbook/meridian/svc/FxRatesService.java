package com.tradenotbook.meridian.svc;

import com.tradenotbook.meridian.support.Json;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Live FX rates proxy for the Lot Size Calculator (port of
 * src/app/api/fx-rates/route.ts). Sources open.er-api.com (free, no key,
 * ~160 currencies, daily refresh). Cached in memory for 1 hour; falls
 * back to an embedded snapshot when the upstream is unreachable so the
 * calculator keeps working offline.
 */
@Service
public class FxRatesService {

    private static final String UPSTREAM = "https://open.er-api.com/v6/latest/USD";
    private static final long CACHE_TTL_MS = 60 * 60 * 1000L;

    /** Approximate late-2026 snapshot — only used when the live API fails. */
    private static final Map<String, Double> FALLBACK = Map.ofEntries(
            Map.entry("USD", 1.0), Map.entry("EUR", 0.924), Map.entry("GBP", 0.771),
            Map.entry("INR", 93.1), Map.entry("JPY", 160.7), Map.entry("AUD", 1.53),
            Map.entry("CAD", 1.36), Map.entry("CHF", 0.852), Map.entry("SGD", 1.34),
            Map.entry("HKD", 7.78), Map.entry("SEK", 10.4), Map.entry("NOK", 10.9),
            Map.entry("DKK", 6.89), Map.entry("PLN", 3.98), Map.entry("MXN", 17.6),
            Map.entry("ZAR", 18.2), Map.entry("TRY", 38.5), Map.entry("CNH", 7.15),
            Map.entry("BRL", 5.8), Map.entry("NZD", 1.68));

    private record CacheEntry(long at, Map<String, Object> payload) {
    }

    private volatile CacheEntry cache;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    public Map<String, Object> rates(boolean fresh) {
        long now = System.currentTimeMillis();
        if (!fresh && cache != null && now - cache.at() < CACHE_TTL_MS) {
            return cache.payload();
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(UPSTREAM))
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json")
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            Map<String, Object> data = Json.M.readValue(res.body(),
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
            boolean ok = res.statusCode() >= 200 && res.statusCode() < 300
                    && "success".equals(data.get("result"))
                    && data.get("rates") instanceof Map;
            if (!ok) throw new IllegalStateException("upstream returned " + res.statusCode());

            Map<String, Object> payload = Json.obj();
            payload.put("ok", true);
            payload.put("live", true);
            payload.put("base", "USD");
            payload.put("fetchedAt", Instant.ofEpochMilli(now).toString());
            payload.put("updatedAt", data.get("time_last_update_utc"));
            payload.put("rates", data.get("rates"));
            cache = new CacheEntry(now, payload);
            return payload;
        } catch (Exception e) {
            if (cache != null) {
                return cache.payload();
            }
            Map<String, Object> payload = Json.obj();
            payload.put("ok", true);
            payload.put("live", false);
            payload.put("base", "USD");
            payload.put("fetchedAt", Instant.ofEpochMilli(now).toString());
            payload.put("updatedAt", null);
            payload.put("rates", new LinkedHashMap<>(FALLBACK));
            payload.put("warning", "Live FX rates unavailable — using approximate fallback rates.");
            return payload;
        }
    }
}
