package com.tradenotbook.meridian.layers;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * LAYERS 2 / 4 / 9 / 12 — port of src/lib/layers/with-api.ts: the API
 * guard every /api route passes through.
 *
 * Per the guide's "how a request travels" order:
 *   1. assign a request id (L12 — links every log line of one request)
 *   2. identify the caller (L4/L9 — user id header, else IP)
 *   3. rate limit before doing work (L9 — 429 + Retry-After on excess)
 *   4. run the handler with validated input (L2 — 400/404/403/429/5xx codes)
 *   5. measure latency, record metrics and one structured access log (L12)
 *   6. catch every error: generic message out, details to logs (L2/L12)
 */
@Component
@Order(2)
public class ApiGuardFilter extends OncePerRequestFilter {

    private static final String GENERIC_500 =
            "Something went wrong on our side. The error was logged — please retry.";

    private final RateLimiter rateLimiter;
    private final Metrics metrics;
    private final Logs logs;

    public ApiGuardFilter(RateLimiter rateLimiter, Metrics metrics, Logs logs) {
        this.rateLimiter = rateLimiter;
        this.metrics = metrics;
        this.logs = logs;
    }

    /** Route-specific rule on top of the global ceiling (L9), by method+path. */
    static RateLimiter.Rule ruleFor(String method, String path) {
        if ("POST".equals(method) && path.startsWith("/api/reports/trade-ai")) return RateLimiter.RULE_AI;
        if ("POST".equals(method) && ("/api/import".equals(path) || "/api/trades/bulk".equals(path))) {
            return RateLimiter.RULE_IMPORT;
        }
        if ("POST".equals(method) && "/api/system/backups".equals(path)) return RateLimiter.RULE_BACKUP;
        if (path.startsWith("/api/news") || path.startsWith("/api/fx-rates")) return RateLimiter.RULE_PROXY;
        return null;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // health probe deliberately bypasses the guard (port of the plain GET() in health/route.ts)
        return !request.getRequestURI().startsWith("/api/") || request.getRequestURI().startsWith("/api/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long started = System.currentTimeMillis();
        String requestId = logs.newRequestId();
        req.setAttribute("api.requestId", requestId);
        String route = req.getMethod() + " " + req.getRequestURI();
        String ip = firstHeader(req, "x-forwarded-for") != null ? firstHeader(req, "x-forwarded-for")
                : (req.getHeader("x-real-ip") != null ? req.getHeader("x-real-ip") : "local");
        String identity = RateLimiter.callerIdentity(req.getHeader("x-user-id"), req.getHeader("x-forwarded-for"));

        // L9: global ceiling first
        RateLimiter.Decision global = rateLimiter.rateLimit(RateLimiter.RULE_GLOBAL, identity);
        if (!global.ok()) {
            reject(res, requestId, route, req.getMethod(), started, 429,
                    "Too many requests — slow down for a moment and retry.",
                    global.retryAfterSec(), identity);
            return;
        }

        // L9: route-specific rule (AI, import, backup, proxy)
        RateLimiter.Rule rule = ruleFor(req.getMethod(), req.getRequestURI());
        RateLimiter.Decision decision = null;
        if (rule != null) {
            decision = rateLimiter.rateLimit(rule, identity);
            if (!decision.ok()) {
                String msg = rule == RateLimiter.RULE_AI
                        ? "AI review limit reached. Please wait a moment before requesting another review."
                        : "Rate limit reached for this action. Please retry shortly.";
                reject(res, requestId, route, req.getMethod(), started, 429, msg, decision.retryAfterSec(), identity);
                return;
            }
        }

        RateLimiter.Decision finalDecision = decision != null ? decision : global;
        metrics.beginRequest();
        int status = 200;
        try {
            try {
                chain.doFilter(req, res);
                status = res.getStatus();
            } catch (Exception e) {
                // L2: generic message to the user, full details only to logs (L12)
                status = 500;
                writeJson(res, 500, Map.of("error", GENERIC_500));
                logError(route, req, requestId, e, System.currentTimeMillis() - started, ip);
            }
        } finally {
            long latencyMs = System.currentTimeMillis() - started;
            metrics.endRequest(route, status, latencyMs);

            String level = status >= 500 ? "error" : status >= 400 ? "warn" : "info";
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("identity", identity);
            extra.put("remaining", finalDecision.remaining());
            logs.log(level, route + " → " + status, requestId, route, req.getMethod(), status,
                    latencyMs, ip, extra);

            if (!res.isCommitted()) res.setHeader("X-Request-Id", requestId);
        }
    }

    private void reject(HttpServletResponse res, String requestId, String route, String method, long started,
                        int status, String message, int retryAfterSec, String identity) {
        long latencyMs = System.currentTimeMillis() - started;
        metrics.endRequest(route, status, latencyMs);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", message);
        writeJson(res, status, body);
        res.setHeader("Retry-After", String.valueOf(retryAfterSec));
        res.setHeader("X-Request-Id", requestId);
        logs.log("warn", route + " → " + status, requestId, route, method, status, latencyMs,
                "local", Map.of("identity", identity));
    }

    private void logError(String route, HttpServletRequest req, String requestId, Exception e,
                          long latencyMs, String ip) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("name", e.getClass().getSimpleName());
        String stack = e.getMessage();
        extra.put("stack", stack);
        logs.log("error", "unhandled error on " + route + ": " + e.getMessage(),
                requestId, route, req.getMethod(), 500, latencyMs, ip, extra);
    }

    private static String firstHeader(HttpServletRequest req, String name) {
        String v = req.getHeader(name);
        if (v == null || v.isBlank()) return null;
        return v.split(",")[0].trim();
    }

    private static void writeJson(HttpServletResponse res, int status, Map<String, ?> body) {
        try {
            res.setStatus(status);
            res.setContentType("application/json");
            res.setCharacterEncoding(StandardCharsets.UTF_8.name());
            res.getWriter().write(com.tradenotbook.meridian.support.Json.write(body));
        } catch (IOException ignored) {
            /* response already gone */
        }
    }
}
