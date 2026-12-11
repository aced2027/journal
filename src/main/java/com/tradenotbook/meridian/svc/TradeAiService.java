package com.tradenotbook.meridian.svc;

import com.tradenotbook.meridian.domain.Execution;
import com.tradenotbook.meridian.domain.PlaybookRule;
import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.domain.TradeAttachment;
import com.tradenotbook.meridian.domain.TradeRuleCheck;
import com.tradenotbook.meridian.layers.TtlCache;
import com.tradenotbook.meridian.layers.UsageService;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * AI Individual Trade Report (port of src/app/api/reports/trade-ai/route.ts),
 * hardened with the 13-layers framework:
 *
 *   L2  validated input, correct 400/404/429/502 codes, system prompt
 *       stays server-side, generic error messages out
 *   L9  token-bucket rate limit (ApiGuardFilter) + daily quota (50/day)
 *       checked against the AiUsageLog table before spending
 *   L10 versioned response cache — tradeId + trade.updatedAt + PROMPT_VERSION
 *       in the key, so editing the trade invalidates naturally
 *   L12 usage trace per call: model, chars in/out, latency, est. cost —
 *       persisted to AiUsageLog
 *   L13 graceful degradation: if the provider fails, serve the last cached
 *       report for this trade with `stale: true` instead of an error
 */
@Service
public class TradeAiService {

    /** Bump to invalidate every cached report after a prompt change (L10). */
    private static final String PROMPT_VERSION = "trade-report-v1";
    private static final long CACHE_TTL_MS = 60 * 60 * 1000L;
    private static final int DAILY_QUOTA = 50;
    private static final String ROUTE = "POST /api/reports/trade-ai";

    private static final String SYSTEM_PROMPT = """
            You are the desk risk manager at a proprietary trading firm, producing an Individual Trade Performance Report for the trader's journal.

            ABSOLUTE GROUNDING RULES:
            - You may ONLY reference facts present in the provided TRADE RECORD and chart screenshots.
            - NEVER invent indicators, news events, prices, statistics, or market context that are not in the record.
            - If something is not recorded, say "not recorded" or omit it — do not speculate.
            - All numbers you quote must come verbatim from the record.
            - Before writing any claim, re-check it against the record. In particular: if the record shows a stop loss or take profit value, you must NOT claim it is missing; if it shows "not recorded", you must NOT claim one exists.
            - Screenshots are the trader's own chart captures for this trade; you may describe what is visible on them.

            Return STRICT JSON only (no markdown fences, no prose outside JSON) with exactly this shape:
            {
              "headline": "one-line verdict of the trade (max 12 words)",
              "summary": "3-5 sentence performance review grounded in the record",
              "scorecard": { "planning": 0-10, "entryExecution": 0-10, "riskManagement": 0-10, "tradeManagement": 0-10, "exitQuality": 0-10, "discipline": 0-10, "overall": 0-10 },
              "strengths": ["2-4 evidence-based strengths"],
              "weaknesses": ["2-4 evidence-based weaknesses"],
              "improvementPlan": ["3-5 concrete, actionable improvements tied to the record"],
              "groundedFacts": ["4-6 bullet facts you verified from the record (with numbers)"],
              "riskFlags": ["any red flags: revenge patterns, sizing errors, missing stops, rule failures — empty array if none"]
            }""";

    private final TtlCache<Map<String, Object>> reportCache =
            new TtlCache<>("ai-trade-report", CACHE_TTL_MS);

    private final TradeRepo tradeRepo;
    private final ExecutionRepo executionRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final PlaybookRuleRepo playbookRuleRepo;
    private final UsageService usageService;
    private final Serializers serializers;

    private final String baseUrl;
    private final String apiKey;
    private final String modelVision;
    private final String modelText;
    private final Duration timeout;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    public TradeAiService(TradeRepo tradeRepo, ExecutionRepo executionRepo, TradeAttachmentRepo attachmentRepo,
                          TradeRuleCheckRepo ruleCheckRepo, PlaybookRuleRepo playbookRuleRepo,
                          UsageService usageService, Serializers serializers,
                          @Value("${ai.base-url}") String baseUrl,
                          @Value("${ai.api-key}") String apiKey,
                          @Value("${ai.model-vision}") String modelVision,
                          @Value("${ai.model-text}") String modelText,
                          @Value("${ai.timeout-ms:60000}") long timeoutMs) {
        this.tradeRepo = tradeRepo;
        this.executionRepo = executionRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.playbookRuleRepo = playbookRuleRepo;
        this.usageService = usageService;
        this.serializers = serializers;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.modelVision = modelVision;
        this.modelText = modelText;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    /* ------------------------------ dossier -------------------------------- */

    private String buildDossier(Trade t, List<Execution> executions, List<TradeAttachment> attachments,
                                List<TradeRuleCheck> checks) {
        int dir = "LONG".equals(t.side) ? 1 : -1;
        Double gross = t.exitPrice != null ? (t.exitPrice - t.entryPrice) * dir * t.quantity * t.multiplier : null;
        Double net = gross != null ? gross - (t.commission + t.fees + t.swap) : null;
        Double risk = t.plannedRisk > 0 ? t.plannedRisk
                : t.stopLoss != null ? Math.abs(t.entryPrice - t.stopLoss) * t.quantity * t.multiplier : null;
        Double rMultiple = net != null && risk != null && risk != 0 ? net / risk : null;
        Long holdMin = t.exitTime != null ? (t.exitTime.toEpochMilli() - t.entryTime.toEpochMilli()) / 60000 : null;

        StringBuilder checksText = new StringBuilder();
        for (TradeRuleCheck c : checks) {
            PlaybookRule r = playbookRuleRepo.findById(c.ruleId).orElse(null);
            checksText.append("- [").append(c.passed ? "PASS" : "FAIL").append("] (")
                    .append(r == null ? "rule" : r.category).append(") ")
                    .append(r == null ? "" : r.text).append("\n");
        }

        String last6 = t.id.length() > 6 ? t.id.substring(t.id.length() - 6).toUpperCase() : t.id.toUpperCase();
        return String.join("\n", List.of(
                "TRADE RECORD #" + last6,
                "Account: " + t.accountId,
                "Instrument: " + t.symbol + " (" + t.instrumentClass + ", multiplier " + Json.jsNum(t.multiplier) + ", tick " + Json.jsNum(t.tickSize) + ")",
                "Direction: " + t.side + ", Quantity: " + Json.jsNum(t.quantity),
                "Entry: " + Json.jsNum(t.entryPrice) + " at " + t.entryTime + " (session: " + t.session + ", style: " + (t.style.isEmpty() ? "n/a" : t.style) + ", timeframe: " + (t.timeframe.isEmpty() ? "n/a" : t.timeframe) + ")",
                "Exit: " + (t.exitPrice != null ? Json.jsNum(t.exitPrice) : "STILL OPEN") + (t.exitTime != null ? " at " + t.exitTime : ""),
                "Stop loss: " + (t.stopLoss != null ? Json.jsNum(t.stopLoss) : "not recorded") + " | Take profit: " + (t.takeProfit != null ? Json.jsNum(t.takeProfit) : "not recorded"),
                "Commissions/fees/swap: " + Json.jsNum(t.commission) + "/" + Json.jsNum(t.fees) + "/" + Json.jsNum(t.swap),
                "Gross P&L: " + (gross != null ? String.format("%.2f", gross) : "n/a (open)") + " | Net P&L: " + (net != null ? String.format("%.2f", net) : "n/a (open)") + " | R multiple: " + (rMultiple != null ? String.format("%.2f", rMultiple) : "n/a"),
                "Hold time: " + (holdMin != null ? holdMin + " minutes" : "open"),
                "MAE (max adverse excursion, $): " + Json.jsNum(t.mae) + " | MFE (max favorable excursion, $): " + Json.jsNum(t.mfe),
                "Execution rating (1-5): " + t.rating,
                "Setup label: " + (t.setup.isEmpty() ? "n/a" : t.setup) + " | Market condition: " + (t.marketCondition.isEmpty() ? "n/a" : t.marketCondition),
                "Emotions — pre: " + (t.emotionPre.isEmpty() ? "n/a" : t.emotionPre) + ", during: " + (t.emotionDuring.isEmpty() ? "n/a" : t.emotionDuring) + ", post: " + (t.emotionPost.isEmpty() ? "n/a" : t.emotionPost),
                "Mistakes recorded: " + String.join("; ", Json.stringArray(t.mistakes)),
                "Tags: " + (serializers.tagRefs(t.id).isEmpty() ? "none"
                        : String.join(", ", serializers.tagRefs(t.id).stream().map(x -> String.valueOf(x.get("name"))).toList())),
                "Trader notes: " + (t.notes.isEmpty() ? "none" : t.notes),
                "Lessons learned: " + (t.lessons.isEmpty() ? "none" : t.lessons),
                "Mistakes to avoid next time: " + (t.mistakesNext.isEmpty() ? "none" : t.mistakesNext),
                "Executions ledger: " + (executions.isEmpty() ? "n/a"
                        : String.join(" | ", executions.stream()
                        .map(e -> e.kind + " " + e.side + " " + Json.jsNum(e.quantity) + " @ " + Json.jsNum(e.price) + " (" + e.time + ")")
                        .toList())),
                "Strategy rule checklist adherence: " + (checks.isEmpty() ? "no playbook assigned" : "\n" + checksText),
                "Chart screenshots attached: " + attachments.size() + " (" + (attachments.isEmpty() ? "none"
                        : String.join(", ", attachments.stream().map(a -> a.name).toList())) + ")"));
    }

    /** Convert attachment data (public path or data URL) into a data URL for the model. */
    private static String attachmentToImageUrl(String data) {
        if (data.startsWith("data:")) return data;
        if (data.startsWith("/seed/")) {
            try {
                ClassPathResource res = new ClassPathResource("static" + data);
                byte[] buf = res.getInputStream().readAllBytes();
                String mime = data.toLowerCase().endsWith(".jpg") || data.toLowerCase().endsWith(".jpeg")
                        ? "image/jpeg" : "image/png";
                return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(buf);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /* --------------------------- response shaping ---------------------------- */

    @SuppressWarnings("unchecked")
    static Map<String, Object> extractJson(String text) {
        if (text == null) return null;
        String[] cleaned = text.replace("```json", "```").split("```");
        for (String chunkRaw : cleaned) {
            String chunk = chunkRaw.trim();
            if (chunk.startsWith("{")) {
                Map<String, Object> parsed = tryParseObject(chunk);
                if (parsed != null && parsed.get("scorecard") != null) return normalizeReport(parsed);
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            Map<String, Object> parsed = tryParseObject(text.substring(start, end + 1));
            if (parsed != null && parsed.get("scorecard") != null) return normalizeReport(parsed);
        }
        return null;
    }

    private static Map<String, Object> tryParseObject(String s) {
        try {
            return Json.M.readValue(s, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return null;
        }
    }

    private static double num(Object v) {
        double d = v instanceof Number n ? n.doubleValue() : 0;
        return Math.max(0, Math.min(10, d));
    }

    private static List<String> arr(Object v, int cap) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> l) {
            for (int i = 0; i < l.size() && i < cap; i++) out.add(String.valueOf(l.get(i)));
        }
        return out;
    }

    private static Map<String, Object> normalizeReport(Map<String, Object> r) {
        Map<String, Object> sc = r.get("scorecard") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        Map<String, Object> scorecard = Json.obj();
        scorecard.put("planning", num(sc.get("planning")));
        scorecard.put("entryExecution", num(sc.getOrDefault("entryExecution", sc.get("entry_execution"))));
        scorecard.put("riskManagement", num(sc.getOrDefault("riskManagement", sc.get("risk_management"))));
        scorecard.put("tradeManagement", num(sc.getOrDefault("tradeManagement", sc.get("trade_management"))));
        scorecard.put("exitQuality", num(sc.getOrDefault("exitQuality", sc.get("exit_quality"))));
        scorecard.put("discipline", num(sc.get("discipline")));
        scorecard.put("overall", num(sc.get("overall")));

        Map<String, Object> out = Json.obj();
        out.put("headline", String.valueOf(r.getOrDefault("headline", "Trade Review")));
        out.put("summary", String.valueOf(r.getOrDefault("summary", "")));
        out.put("scorecard", scorecard);
        out.put("strengths", arr(r.get("strengths"), 8));
        out.put("weaknesses", arr(r.get("weaknesses"), 8));
        out.put("improvementPlan", arr(r.getOrDefault("improvementPlan", r.get("improvement_plan")), 8));
        out.put("groundedFacts", arr(r.getOrDefault("groundedFacts", r.get("grounded_facts")), 8));
        out.put("riskFlags", arr(r.getOrDefault("riskFlags", r.get("risk_flags")), 8));
        return out;
    }

    /* ------------------------------ provider -------------------------------- */

    /** one chat completion against any OpenAI-compatible endpoint; null on failure. */
    private String chatCompletion(String model, String systemPrompt, Object userContent) {
        if (apiKey == null || apiKey.isBlank()) return null;
        try {
            Map<String, Object> body = Json.obj();
            body.put("model", model);
            List<Map<String, Object>> messages = new ArrayList<>();
            messages.add(Map.of("role", "assistant", "content", systemPrompt));
            messages.add(Map.of("role", "user", "content", userContent));
            body.put("messages", messages);

            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl.replaceAll("/$", "") + "/chat/completions"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) return null;
            Map<String, Object> parsed = Json.M.readValue(res.body(),
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
            List<Map<String, Object>> choices = (List<Map<String, Object>>) (List<?>) parsed.getOrDefault("choices", List.of());
            if (choices.isEmpty()) return null;
            Object content = ((Map<String, Object>) choices.get(0).get("message")).get("content");
            return content == null ? null : String.valueOf(content);
        } catch (Exception e) {
            return null;
        }
    }

    /* ------------------------------- handler -------------------------------- */

    public record AiOutcome(Map<String, Object> payload, int status, String cacheHeader) {
    }

    private long callsToday() {
        Instant startOfDay = java.time.LocalDate.now()
                .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();
        return usageService.countToday(ROUTE, startOfDay);
    }

    @SuppressWarnings("unchecked")
    public AiOutcome report(Map<String, Object> body, String requestId) {
        String tradeId = body.get("tradeId") == null ? "" : String.valueOf(body.get("tradeId"));
        if (tradeId.isBlank()) {
            throw new com.tradenotbook.meridian.api.ApiException(400, "tradeId required");
        }
        Trade trade = tradeRepo.findById(tradeId).orElse(null);
        if (trade == null) throw new com.tradenotbook.meridian.api.ApiException(404, "Trade not found");

        // L10: versioned cache hit? serve instantly, no spend
        String cacheKey = TtlCache.versionedKey(PROMPT_VERSION, trade.id, String.valueOf(trade.updatedAt.toEpochMilli()));
        TtlCache.Hit<Map<String, Object>> hit = reportCache.get(cacheKey);
        if (hit.hit()) {
            Map<String, Object> payload = new java.util.LinkedHashMap<>(hit.value());
            payload.put("cached", true);
            return new AiOutcome(payload, 200, "HIT");
        }

        // L9: daily quota — the hard ceiling on the AI bill for this deployment
        long used = callsToday();
        if (used >= DAILY_QUOTA) {
            throw new com.tradenotbook.meridian.api.ApiException(429,
                    "Daily AI review limit reached (" + DAILY_QUOTA + "/day). Cached reports remain available — try again tomorrow.");
        }

        String dossier = buildDossier(trade,
                executionRepo.findByTradeIdOrderByTimeAsc(trade.id),
                attachmentRepo.findByTradeIdOrderByCreatedAtAsc(trade.id),
                ruleCheckRepo.findByTradeId(trade.id));
        List<String> imageUrls = new ArrayList<>();
        for (TradeAttachment a : attachmentRepo.findByTradeIdOrderByCreatedAtAsc(trade.id)) {
            String url = attachmentToImageUrl(a.data);
            if (url != null) imageUrls.add(url);
            if (imageUrls.size() >= 5) break;
        }

        String userText = "Analyze this trade for the Individual Trade Performance Report.\n\n" + dossier;
        long started = System.currentTimeMillis();

        Map<String, Object> report = null;
        String model = modelVision;
        int completionChars = 0;
        String failure = null;

        // 1) multimodal attempt with chart screenshots
        if (!imageUrls.isEmpty()) {
            try {
                List<Map<String, Object>> contentParts = new ArrayList<>();
                contentParts.add(Map.of("type", "text", "text", userText));
                for (String url : imageUrls) {
                    contentParts.add(Map.of("type", "image_url", "image_url", Map.of("url", url)));
                }
                String completion = chatCompletion(modelVision, SYSTEM_PROMPT, contentParts);
                if (completion != null) {
                    completionChars = completion.length();
                    report = extractJson(completion);
                }
            } catch (Exception e) {
                failure = "vision:" + e.getClass().getSimpleName();
            }
        }

        // 2) text-only fallback / no screenshots
        if (report == null) {
            model = modelText;
            String completion = chatCompletion(modelText, SYSTEM_PROMPT, userText);
            if (completion != null) {
                completionChars = completion.length();
                report = extractJson(completion);
            }
        }

        long latencyMs = System.currentTimeMillis() - started;

        // L12: usage trace — chars (never payloads), latency, est. cost, request id
        usageService.recordAiUsage(requestId, ROUTE, model,
                userText.length() + SYSTEM_PROMPT.length(), completionChars, latencyMs,
                report != null, report == null ? (failure != null ? failure : "unparseable") : null, false);

        // L13: graceful degradation — provider down? serve the last good report
        if (report == null) {
            TtlCache.Stale<Map<String, Object>> stale = reportCache.peekStale();
            if (stale != null) {
                Map<String, Object> payload = new java.util.LinkedHashMap<>(stale.value());
                payload.put("stale", true);
                payload.put("cached", true);
                return new AiOutcome(payload, 200, "STALE");
            }
            Map<String, Object> err = Json.obj();
            err.put("__status__", 502);
            err.put("error", "The AI service is unavailable right now. Please retry in a moment.");
            return new AiOutcome(err, 502, "MISS");
        }

        // L10: store under the versioned key — editing the trade changes updatedAt → new key
        reportCache.set(cacheKey, report);
        return new AiOutcome(report, 200, "MISS");
    }
}
