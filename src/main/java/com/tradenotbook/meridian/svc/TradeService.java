package com.tradenotbook.meridian.svc;

import com.tradenotbook.meridian.api.ApiException;
import com.tradenotbook.meridian.domain.Execution;
import com.tradenotbook.meridian.domain.PlaybookRule;
import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.domain.TradeAttachment;
import com.tradenotbook.meridian.domain.TradeRuleCheck;
import com.tradenotbook.meridian.domain.TradeTag;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trade mutations (port of createTradeFromInput / updateTradeFromInput /
 * validateImageDataUrl in src/lib/meridian/server/serialize.ts plus the
 * route-level validation from src/app/api/trades/route.ts).
 */
@Service
public class TradeService {

    private static final Pattern DATA_URL = Pattern.compile("^data:(image/(png|jpeg|jpg|webp));base64,(.+)$", Pattern.CASE_INSENSITIVE);
    private static final int MAX_ATTACHMENTS = 5;
    private static final double MAX_IMAGE_BYTES = 4.5 * 1024 * 1024;

    private final TradeRepo tradeRepo;
    private final ExecutionRepo executionRepo;
    private final TradeTagRepo tradeTagRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final PlaybookRuleRepo playbookRuleRepo;
    private final Serializers serializers;

    public TradeService(TradeRepo tradeRepo, ExecutionRepo executionRepo, TradeTagRepo tradeTagRepo,
                         TradeAttachmentRepo attachmentRepo, TradeRuleCheckRepo ruleCheckRepo,
                         PlaybookRuleRepo playbookRuleRepo, Serializers serializers) {
        this.tradeRepo = tradeRepo;
        this.executionRepo = executionRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.playbookRuleRepo = playbookRuleRepo;
        this.serializers = serializers;
    }

    /* ------------------------------ validation ------------------------------ */

    public record AttachmentIn(String name, String mimeType, int size, String data) {
    }

    /** validated + normalised trade input (route-level zod schema equivalent). */
    public static class Input {
        public String id;
        public String accountId;
        public String symbol;
        public String instrumentClass;
        public String side;
        public double quantity;
        public double multiplier;
        public double tickSize;
        public double pipSize;
        public double entryPrice;
        public Double exitPrice;
        public Double stopLoss;
        public Double takeProfit;
        public Instant entryTime;
        public Instant exitTime;
        public double commission;
        public double fees;
        public double swap;
        public String status;
        public String playbookId;
        public String session;
        public String style = "";
        public int rating;
        public String setup;
        public List<String> mistakes = new ArrayList<>();
        public String marketCondition;
        public String timeframe;
        public String emotionPre;
        public String emotionDuring;
        public String emotionPost;
        public String lessons;
        public String mistakesNext;
        public String notes;
        public boolean expiredOption;
        public double mae;
        public double mfe;
        public double plannedRisk;
        public List<String> tagIds = new ArrayList<>();
        public List<AttachmentIn> attachments = new ArrayList<>();
    }

    private static final Set<String> INSTRUMENT_CLASSES = Set.of("future", "forex", "equity", "option", "crypto");
    private static final Set<String> SIDES = Set.of("LONG", "SHORT");
    private static final Set<String> STATUSES = Set.of("OPEN", "CLOSED", "EXPIRED");

    /** lenient: single-value or array-of-one extraction helper for double fields. */
    private static Double asDouble(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String asText(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static Instant asInstant(Object v) {
        if (v == null) return null;
        try {
            return Instant.parse(String.valueOf(v));
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /** throws ApiException(400, details…) mirroring the zod error envelope. */
    public static Input parseAndValidate(Map<String, Object> body) {
        List<Map<String, Object>> issues = new ArrayList<>();

        Input in = new Input();
        in.id = body.get("id") == null ? null : String.valueOf(body.get("id"));
        in.accountId = asText(body.get("accountId"));
        in.symbol = asText(body.get("symbol"));
        in.instrumentClass = asText(body.get("instrumentClass"));
        in.side = asText(body.get("side"));
        in.quantity = body.get("quantity") instanceof Number n ? n.doubleValue() : 0;
        in.multiplier = body.get("multiplier") instanceof Number n ? n.doubleValue() : 0;
        in.tickSize = body.get("tickSize") instanceof Number n ? n.doubleValue() : 0;
        in.pipSize = body.get("pipSize") instanceof Number n ? n.doubleValue() : 0;
        in.entryPrice = body.get("entryPrice") instanceof Number n ? n.doubleValue() : 0;
        in.exitPrice = asDouble(body.get("exitPrice"));
        in.stopLoss = asDouble(body.get("stopLoss"));
        in.takeProfit = asDouble(body.get("takeProfit"));
        in.entryTime = asInstant(body.get("entryTime"));
        in.exitTime = asInstant(body.get("exitTime"));
        in.commission = body.get("commission") instanceof Number n ? n.doubleValue() : 0;
        in.fees = body.get("fees") instanceof Number n ? n.doubleValue() : 0;
        in.swap = body.get("swap") instanceof Number n ? n.doubleValue() : 0;
        in.status = asText(body.get("status"));
        in.playbookId = body.get("playbookId") == null ? null : String.valueOf(body.get("playbookId"));
        in.session = asText(body.get("session"));
        in.style = asText(body.get("style"));
        in.rating = body.get("rating") instanceof Number n ? n.intValue() : 0;
        in.setup = asText(body.get("setup"));
        in.mistakes = Json.stringArray(Json.write(body.getOrDefault("mistakes", List.of())));
        in.marketCondition = asText(body.get("marketCondition"));
        in.timeframe = asText(body.get("timeframe"));
        in.emotionPre = asText(body.get("emotionPre"));
        in.emotionDuring = asText(body.get("emotionDuring"));
        in.emotionPost = asText(body.get("emotionPost"));
        in.lessons = asText(body.get("lessons"));
        in.mistakesNext = asText(body.get("mistakesNext"));
        in.notes = asText(body.get("notes"));
        in.expiredOption = Boolean.TRUE.equals(body.get("expiredOption"));
        in.mae = body.get("mae") instanceof Number n ? n.doubleValue() : 0;
        in.mfe = body.get("mfe") instanceof Number n ? n.doubleValue() : 0;
        in.plannedRisk = body.get("plannedRisk") instanceof Number n ? n.doubleValue() : 0;

        for (Object t : body.getOrDefault("tagIds", List.of()) instanceof List<?> l ? l : List.of()) {
            in.tagIds.add(String.valueOf(t));
        }
        Object attsRaw = body.get("attachments");
        if (attsRaw instanceof List<?> list) {
            int count = 0;
            for (Object a : list) {
                if (count >= MAX_ATTACHMENTS) {
                    issues.add(Map.of("path", "attachments", "message", "Array must contain at most 5 element(s)"));
                    break;
                }
                if (a instanceof Map<?, ?> am) {
                    in.attachments.add(new AttachmentIn(
                            mapStr(am, "name"),
                            mapStr(am, "mimeType"),
                            am.get("size") instanceof Number n ? n.intValue() : 0,
                            mapStr(am, "data")));
                    count++;
                }
            }
        }

        // schema checks (zod equivalent)
        if (in.accountId.isBlank()) issues.add(issue("accountId", "Required"));
        if (in.symbol.isBlank()) issues.add(issue("symbol", "Required"));
        else if (in.symbol.length() > 40) issues.add(issue("symbol", "max 40 chars"));
        if (!INSTRUMENT_CLASSES.contains(in.instrumentClass))
            issues.add(issue("instrumentClass", "must be future|forex|equity|option|crypto"));
        if (!SIDES.contains(in.side)) issues.add(issue("side", "must be LONG or SHORT"));
        if (in.quantity <= 0) issues.add(issue("quantity", "must be positive"));
        if (in.multiplier <= 0) issues.add(issue("multiplier", "must be positive"));
        if (in.tickSize <= 0) issues.add(issue("tickSize", "must be positive"));
        if (in.pipSize < 0) issues.add(issue("pipSize", "must be non-negative"));
        if (in.entryTime == null) issues.add(issue("entryTime", "Required"));
        if (!STATUSES.contains(in.status)) issues.add(issue("status", "must be OPEN|CLOSED|EXPIRED"));
        if (in.rating < 1 || in.rating > 5) issues.add(issue("rating", "1-5"));

        if (!issues.isEmpty()) {
            Map<String, Object> err = Json.obj();
            err.put("error", "Invalid trade payload");
            err.put("details", issues.size() > 6 ? issues.subList(0, 6) : issues);
            throw new ApiException(400, Json.write(err));
        }
        return in;
    }

    private static Map<String, Object> issue(String path, String message) {
        Map<String, Object> m = Json.obj();
        m.put("path", path);
        m.put("message", message);
        return m;
    }

    /** null-safe String.valueOf for values read out of a wildcard-typed map. */
    private static String mapStr(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    /* --------------------------- image validation --------------------------- */

    /** magic-byte validation for data-URL attachments (public /seed paths allowed). */
    public static String validateImageDataUrl(String dataUrl) {
        Matcher m = DATA_URL.matcher(dataUrl);
        if (!m.matches()) return "Only PNG, JPEG or WEBP data URLs accepted";
        String claimed = m.group(1).toLowerCase();
        byte[] buf;
        try {
            buf = Base64.getDecoder().decode(m.group(3));
        } catch (IllegalArgumentException e) {
            return "Invalid base64 payload";
        }
        if (buf.length > MAX_IMAGE_BYTES) return "Image exceeds 4.5 MB";

        boolean isPng = startsWith(buf, new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        boolean isJpeg = startsWith(buf, new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff});
        boolean isWebp = buf.length > 12 && new String(buf, 0, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("RIFF")
                && new String(buf, 8, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("WEBP");

        if ("image/png".equals(claimed) && !isPng) return "Content is not a real PNG";
        if (("image/jpeg".equals(claimed) || "image/jpg".equals(claimed)) && !isJpeg) return "Content is not a real JPEG";
        if ("image/webp".equals(claimed) && !isWebp) return "Content is not a real WEBP";
        if (!isPng && !isJpeg && !isWebp) return "Unsupported image signature";
        return null;
    }

    private static boolean startsWith(byte[] buf, byte[] magic) {
        if (buf.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) {
            if (buf[i] != magic[i]) return false;
        }
        return true;
    }

    /* ----------------------------- mutations ------------------------------- */

    @Transactional
    public Map<String, Object> createFromInput(Input input) {
        Trade t = new Trade();
        applyFields(t, input);
        tradeRepo.save(t);

        for (String tagId : input.tagIds) tradeTagRepo.save(new TradeTag(t.id, tagId));

        executionRepo.save(new Execution(t.id, input.entryTime, "LONG".equals(input.side) ? "BUY" : "SELL",
                input.entryPrice, input.quantity, "ENTRY", "Initial fill"));
        if (input.exitPrice != null && input.exitTime != null) {
            executionRepo.save(new Execution(t.id, input.exitTime, "LONG".equals(input.side) ? "SELL" : "BUY",
                    input.exitPrice, input.quantity, "EXIT", "Exit fill"));
        }

        int kept = 0;
        for (AttachmentIn a : input.attachments) {
            if (kept >= MAX_ATTACHMENTS) break;
            TradeAttachment ta = new TradeAttachment();
            ta.tradeId = t.id;
            ta.name = a.name();
            ta.mimeType = a.mimeType();
            ta.size = a.size();
            ta.data = a.data();
            attachmentRepo.save(ta);
            kept++;
        }

        createRuleChecks(t.id, input.playbookId);
        return serialized(t);
    }

    @Transactional
    public Map<String, Object> updateFromInput(String id, Input input) {
        Trade t = tradeRepo.findById(id).orElse(null);
        if (t == null) throw new ApiException(404, "Trade not found");
        String previousPlaybookId = t.playbookId;

        applyFields(t, input);
        tradeRepo.save(t);

        // tags: full replace
        tradeTagRepo.deleteByTradeId(id);
        for (String tagId : input.tagIds) tradeTagRepo.save(new TradeTag(id, tagId));

        // attachments: keep existing (matched by data), add new
        List<TradeAttachment> existingAtts = attachmentRepo.findByTradeIdOrderByCreatedAtAsc(id);
        Set<String> incomingData = new HashSet<>();
        for (AttachmentIn a : input.attachments) incomingData.add(a.data());
        for (TradeAttachment existing : existingAtts) {
            if (!incomingData.contains(existing.data)) attachmentRepo.delete(existing);
        }
        Set<String> existingData = new HashSet<>();
        for (TradeAttachment e : existingAtts) existingData.add(e.data);
        int added = 0;
        for (AttachmentIn a : input.attachments) {
            if (added >= MAX_ATTACHMENTS) break;
            if (!existingData.contains(a.data())) {
                TradeAttachment ta = new TradeAttachment();
                ta.tradeId = id;
                ta.name = a.name();
                ta.mimeType = a.mimeType();
                ta.size = a.size();
                ta.data = a.data();
                attachmentRepo.save(ta);
                added++;
            }
        }

        // executions: rebuild ENTRY/EXIT from current values, preserve PARTIAL/STOP/TARGET
        List<Execution> preserved = new ArrayList<>();
        for (Execution e : executionRepo.findByTradeIdOrderByTimeAsc(id)) {
            if ("PARTIAL".equals(e.kind) || "STOP".equals(e.kind) || "TARGET".equals(e.kind)) preserved.add(e);
        }
        executionRepo.deleteByTradeId(id);
        for (Execution e : preserved) executionRepo.save(e);
        executionRepo.save(new Execution(id, input.entryTime, "LONG".equals(input.side) ? "BUY" : "SELL",
                input.entryPrice, input.quantity, "ENTRY", "Initial fill"));
        if (input.exitPrice != null && input.exitTime != null) {
            executionRepo.save(new Execution(id, input.exitTime, "LONG".equals(input.side) ? "SELL" : "BUY",
                    input.exitPrice, input.quantity, "EXIT", "Exit fill"));
        }

        // rule checks: replace if playbook changed
        if (!java.util.Objects.equals(previousPlaybookId, input.playbookId)) {
            ruleCheckRepo.deleteByTradeId(id);
            createRuleChecks(id, input.playbookId);
        }
        return serialized(t);
    }

    private void createRuleChecks(String tradeId, String playbookId) {
        if (playbookId == null || playbookId.isBlank()) return;
        List<PlaybookRule> rules = playbookRuleRepo.findByPlaybookIdOrderBySortOrderAsc(playbookId);
        for (PlaybookRule r : rules) {
            TradeRuleCheck c = new TradeRuleCheck();
            c.tradeId = tradeId;
            c.ruleId = r.id;
            c.passed = true;
            ruleCheckRepo.save(c);
        }
    }

    private void applyFields(Trade t, Input input) {
        t.accountId = input.accountId;
        t.symbol = input.symbol;
        t.instrumentClass = input.instrumentClass;
        t.side = input.side;
        t.quantity = input.quantity;
        t.multiplier = input.multiplier;
        t.tickSize = input.tickSize;
        t.pipSize = input.pipSize;
        t.entryPrice = input.entryPrice;
        t.exitPrice = input.exitPrice;
        t.stopLoss = input.stopLoss;
        t.takeProfit = input.takeProfit;
        t.entryTime = input.entryTime;
        t.exitTime = input.exitTime;
        t.commission = input.commission;
        t.fees = input.fees;
        t.swap = input.swap;
        t.status = input.status;
        t.playbookId = input.playbookId;
        t.session = input.session;
        t.style = input.style == null ? "" : input.style;
        t.rating = input.rating;
        t.setup = input.setup;
        t.mistakes = Json.write(input.mistakes == null ? List.of() : input.mistakes);
        t.marketCondition = input.marketCondition;
        t.timeframe = input.timeframe;
        t.emotionPre = input.emotionPre;
        t.emotionDuring = input.emotionDuring;
        t.emotionPost = input.emotionPost;
        t.lessons = input.lessons;
        t.mistakesNext = input.mistakesNext;
        t.notes = input.notes;
        t.expiredOption = input.expiredOption;
        t.mae = input.mae;
        t.mfe = input.mfe;
        t.plannedRisk = input.plannedRisk;
        t.updatedAt = Instant.now();
    }

    /** full serialized trade DTO (all relations included). */
    @Transactional
    public Map<String, Object> serialized(Trade t) {
        return serializers.serialized(t);
    }
}
