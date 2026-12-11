package com.tradenotbook.meridian.layers;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LAYER 9 — Rate Limiting (port of src/lib/layers/ratelimit.ts).
 *
 * Token-bucket limiter: allows short bursts while enforcing a steady
 * average rate. Identity defaults to the caller's IP for anonymous
 * traffic. Rejects carry HTTP 429 with Retry-After. In-memory store —
 * for a multi-instance deployment swap this for a shared store such as
 * Redis; the interface stays identical.
 */
@Component
public class RateLimiter {

    /** A named limit: bucket capacity (burst) + full-refill window. */
    public record Rule(String name, int limit, long windowMs) {
    }

    public static final Rule RULE_GLOBAL = new Rule("global-api", 240, 60_000);
    public static final Rule RULE_AI = new Rule("ai-review", 6, 60_000);
    public static final Rule RULE_IMPORT = new Rule("import", 4, 60_000);
    public static final Rule RULE_BACKUP = new Rule("backup", 2, 10 * 60_000);
    public static final Rule RULE_PROXY = new Rule("upstream-proxy", 30, 60_000);

    public record Decision(boolean ok, int remaining, int retryAfterSec) {
    }

    private static final class Bucket {
        double tokens;
        long updatedAt;
    }

    private static final class RuleState {
        final Rule rule;
        final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
        long throttled;
        volatile long lastSweep;

        RuleState(Rule rule) {
            this.rule = rule;
        }
    }

    private final Map<String, RuleState> states = new ConcurrentHashMap<>();

    private RuleState stateOf(Rule rule) {
        return states.computeIfAbsent(rule.name(), k -> new RuleState(rule));
    }

    /** Check (and consume) one token for `identity` under the rule. */
    public Decision rateLimit(Rule rule, String identity) {
        RuleState rs = stateOf(rule);
        long now = System.currentTimeMillis();
        double refillPerMs = (double) rule.limit() / rule.windowMs();

        Bucket b = rs.buckets.computeIfAbsent(identity, k -> {
            Bucket nb = new Bucket();
            nb.tokens = rule.limit();
            nb.updatedAt = now;
            return nb;
        });
        synchronized (b) {
            b.tokens = Math.min(rule.limit(), b.tokens + (now - b.updatedAt) * refillPerMs);
            b.updatedAt = now;
            if (b.tokens >= 1) {
                b.tokens -= 1;
                sweep(rs, now, refillPerMs);
                return new Decision(true, (int) Math.floor(b.tokens), 0);
            }
            rs.throttled++;
            double waitMs = Math.ceil((1 - b.tokens) / refillPerMs);
            sweep(rs, now, refillPerMs);
            return new Decision(false, 0, Math.max(1, (int) Math.ceil(waitMs / 1000)));
        }
    }

    /** Drop idle buckets that have fully refilled (they cost nothing to recreate). */
    private void sweep(RuleState rs, long now, double refillPerMs) {
        if (now - rs.lastSweep < 5 * 60_000) return;
        rs.lastSweep = now;
        rs.buckets.entrySet().removeIf(e -> {
            Bucket b = e.getValue();
            synchronized (b) {
                return b.tokens + (now - b.updatedAt) * refillPerMs >= rs.rule.limit();
            }
        });
    }

    /** Snapshot for the System Ops console. */
    public List<Map<String, Object>> rateLimitStats() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (RuleState rs : states.values()) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("name", rs.rule.name());
            m.put("limit", rs.rule.limit());
            m.put("windowMs", rs.rule.windowMs());
            m.put("activeBuckets", rs.buckets.size());
            m.put("totalThrottled", rs.throttled);
            out.add(m);
        }
        return out;
    }

    /** Extract caller identity: user id header first (L4 hook), then IP. */
    public static String callerIdentity(String userIdHeader, String forwardedFor) {
        if (userIdHeader != null && !userIdHeader.isBlank()) return "user:" + userIdHeader;
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return "ip:" + forwardedFor.split(",")[0].trim();
        }
        return "ip:local";
    }
}
