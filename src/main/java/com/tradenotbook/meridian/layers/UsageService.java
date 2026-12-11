package com.tradenotbook.meridian.layers;

import com.tradenotbook.meridian.domain.AiUsageLog;
import com.tradenotbook.meridian.repo.AiUsageLogRepo;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LAYERS 3 + 12 — AI usage & cost tracking (port of src/lib/layers/usage.ts).
 *
 * Every AI call writes an AiUsageLog row: route, model, input/output size,
 * latency, estimated cost, success and the request id linking it to the
 * structured logs.
 */
@Service
public class UsageService {

    private final AiUsageLogRepo repo;

    public UsageService(AiUsageLogRepo repo) {
        this.repo = repo;
    }

    /**
     * Rough cost model for budget visibility (not billing). GLM-4.6V class
     * multimodal ≈ $0.60/M input chars-equivalent, $1.80/M output; text model
     * ≈ a third of that. Values are estimates and labelled as such.
     */
    static double estimateCostUsd(String model, int promptChars, int completionChars) {
        boolean multimodal = model.contains("v");
        double perMIn = multimodal ? 0.6 : 0.2;
        double perMOut = multimodal ? 1.8 : 0.6;
        return Math.round(((promptChars / 1e6) * perMIn + (completionChars / 1e6) * perMOut) * 1e6) / 1e6;
    }

    public void recordAiUsage(String requestId, String route, String model, int promptChars,
                              int completionChars, long latencyMs, boolean success,
                              String errorKind, boolean cached) {
        try {
            AiUsageLog row = new AiUsageLog();
            row.requestId = requestId;
            row.route = route;
            row.model = model;
            row.promptChars = promptChars;
            row.completionChars = completionChars;
            row.latencyMs = (int) latencyMs;
            row.estCostUsd = cached ? 0 : estimateCostUsd(model, promptChars, completionChars);
            row.success = success;
            row.errorKind = errorKind;
            row.cached = cached;
            repo.save(row);
        } catch (Exception ignored) {
            /* usage logging must never break the request itself */
        }
    }

    /** L9: count of paid (non-cached) AI calls today on a route (daily quota check). */
    public long countToday(String route, Instant startOfDay) {
        return repo.countByRouteAndCachedFalseAndCreatedAtGreaterThanEqual(route, startOfDay);
    }

    public Map<String, Object> usageAggregate() {
        Instant startOfDay = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant();

        List<AiUsageLog> todayRows = repo.findByCreatedAtGreaterThanEqual(startOfDay);
        List<AiUsageLog> all = repo.findAll();

        Map<String, Object> today = new LinkedHashMap<>();
        int todayCalls = todayRows.size();
        double todayCost = todayRows.stream().mapToDouble(r -> r.estCostUsd).sum();
        long todayLatency = todayRows.isEmpty() ? 0
                : Math.round(todayRows.stream().mapToLong(r -> r.latencyMs).average().orElse(0));
        long todayFailures = todayRows.stream().filter(r -> !r.success).count();
        today.put("calls", todayCalls);
        today.put("estCostUsd", round4(todayCost));
        today.put("avgLatencyMs", todayLatency);
        today.put("failures", todayFailures);

        Map<String, Object> total = new LinkedHashMap<>();
        total.put("calls", all.size());
        total.put("estCostUsd", round4(all.stream().mapToDouble(r -> r.estCostUsd).sum()));

        // by route aggregation
        Map<String, List<AiUsageLog>> byRoute = new LinkedHashMap<>();
        for (AiUsageLog r : all) byRoute.computeIfAbsent(r.route, k -> new ArrayList<>()).add(r);
        List<Map<String, Object>> routeAgg = new ArrayList<>();
        for (Map.Entry<String, List<AiUsageLog>> e : byRoute.entrySet()) {
            List<AiUsageLog> rows = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("route", e.getKey());
            m.put("calls", rows.size());
            m.put("estCostUsd", round4(rows.stream().mapToDouble(r -> r.estCostUsd).sum()));
            m.put("avgLatencyMs", Math.round(rows.stream().mapToLong(r -> r.latencyMs).average().orElse(0)));
            routeAgg.add(m);
        }
        routeAgg.sort((a, b) -> Long.compare((long) b.get("calls"), (long) a.get("calls")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", today);
        out.put("total", total);
        out.put("byRoute", routeAgg);
        return out;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
