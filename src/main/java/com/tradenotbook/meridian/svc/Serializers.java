package com.tradenotbook.meridian.svc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tradenotbook.meridian.domain.Account;
import com.tradenotbook.meridian.domain.Execution;
import com.tradenotbook.meridian.domain.ImportTemplate;
import com.tradenotbook.meridian.domain.NotebookFolder;
import com.tradenotbook.meridian.domain.NotebookNote;
import com.tradenotbook.meridian.domain.Playbook;
import com.tradenotbook.meridian.domain.PlaybookRule;
import com.tradenotbook.meridian.domain.Tag;
import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.domain.TradeAttachment;
import com.tradenotbook.meridian.domain.TradeRuleCheck;
import com.tradenotbook.meridian.domain.TradeTag;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TagRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * DTO serialization (port of src/lib/meridian/server/serialize.ts) —
 * guarantees the exact JSON shapes the React client expects.
 */
@Service
public class Serializers {

    private final TagRepo tagRepo;
    private final TradeTagRepo tradeTagRepo;
    private final PlaybookRuleRepo ruleRepo;
    private final ExecutionRepo executionRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;

    public Serializers(TagRepo tagRepo, TradeTagRepo tradeTagRepo, PlaybookRuleRepo ruleRepo,
                       ExecutionRepo executionRepo, TradeAttachmentRepo attachmentRepo,
                       TradeRuleCheckRepo ruleCheckRepo) {
        this.tagRepo = tagRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.ruleRepo = ruleRepo;
        this.executionRepo = executionRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
    }

    /** full serialized trade DTO (all relations included). */
    public Map<String, Object> serialized(Trade t) {
        return trade(t,
                executionRepo.findByTradeIdOrderByTimeAsc(t.id),
                attachmentRepo.findByTradeIdOrderByCreatedAtAsc(t.id),
                ruleCheckRepo.findByTradeId(t.id));
    }

    /* ------------------------------ accounts ------------------------------ */

    public Map<String, Object> account(Account a) {
        Map<String, Object> m = Json.obj();
        m.put("id", a.id);
        m.put("name", a.name);
        m.put("broker", a.broker);
        m.put("currency", a.currency);
        m.put("startingBalance", a.startingBalance);
        m.put("isActive", a.isActive);
        m.put("createdAt", a.createdAt.toString());
        return m;
    }

    /* ------------------------------ playbooks ----------------------------- */

    public Map<String, Object> playbook(Playbook p, List<PlaybookRule> rules) {
        Map<String, Object> m = Json.obj();
        m.put("id", p.id);
        m.put("name", p.name);
        m.put("description", p.description);
        m.put("setup", p.setup);
        m.put("instruments", p.instruments);
        m.put("timeframes", p.timeframes);
        m.put("sessions", p.sessions);
        m.put("riskPerTrade", p.riskPerTrade);
        m.put("category", p.category);
        m.put("isActive", p.isActive);
        m.put("createdAt", p.createdAt.toString());
        if (rules != null) {
            List<Map<String, Object>> rs = new ArrayList<>();
            for (PlaybookRule r : rules) rs.add(rule(r));
            m.put("rules", rs);
        }
        return m;
    }

    public Map<String, Object> rule(PlaybookRule r) {
        Map<String, Object> m = Json.obj();
        m.put("id", r.id);
        m.put("playbookId", r.playbookId);
        m.put("category", r.category);
        m.put("text", r.text);
        m.put("sortOrder", r.sortOrder);
        return m;
    }

    /* -------------------------------- tags -------------------------------- */

    public Map<String, Object> tag(Tag t) {
        Map<String, Object> m = Json.obj();
        m.put("id", t.id);
        m.put("name", t.name);
        m.put("color", t.color);
        return m;
    }

    /** trade.tags[] — resolved tag references ({id, name, color}). */
    public List<Map<String, Object>> tagRefs(String tradeId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TradeTag link : tradeTagRepo.findByTradeId(tradeId)) {
            Tag t = tagRepo.findById(link.tagId).orElse(null);
            if (t != null) out.add(tag(t));
        }
        return out;
    }

    /* ------------------------------- trades -------------------------------- */

    public Map<String, Object> trade(Trade t, List<Execution> executions,
                                     List<TradeAttachment> attachments,
                                     List<TradeRuleCheck> ruleChecks) {
        Map<String, Object> m = Json.obj();
        m.put("id", t.id);
        m.put("accountId", t.accountId);
        m.put("symbol", t.symbol);
        m.put("instrumentClass", t.instrumentClass);
        m.put("side", t.side);
        m.put("quantity", t.quantity);
        m.put("multiplier", t.multiplier);
        m.put("tickSize", t.tickSize);
        m.put("pipSize", t.pipSize);
        m.put("entryPrice", t.entryPrice);
        m.put("exitPrice", t.exitPrice);
        m.put("stopLoss", t.stopLoss);
        m.put("takeProfit", t.takeProfit);
        m.put("entryTime", t.entryTime.toString());
        m.put("exitTime", t.exitTime == null ? null : t.exitTime.toString());
        m.put("commission", t.commission);
        m.put("fees", t.fees);
        m.put("swap", t.swap);
        m.put("status", t.status);
        m.put("playbookId", t.playbookId);
        m.put("session", t.session);
        m.put("style", t.style);
        m.put("rating", t.rating);
        m.put("setup", t.setup);
        m.put("mistakes", Json.stringArray(t.mistakes));
        m.put("marketCondition", t.marketCondition);
        m.put("timeframe", t.timeframe);
        m.put("emotionPre", t.emotionPre);
        m.put("emotionDuring", t.emotionDuring);
        m.put("emotionPost", t.emotionPost);
        m.put("lessons", t.lessons);
        m.put("mistakesNext", t.mistakesNext);
        m.put("notes", t.notes);
        m.put("expiredOption", t.expiredOption);
        m.put("mae", t.mae);
        m.put("mfe", t.mfe);
        m.put("plannedRisk", t.plannedRisk);
        m.put("createdAt", t.createdAt.toString());
        m.put("tags", tagRefs(t.id));
        m.put("executions", executions.stream().map(this::execution).toList());
        m.put("attachments", attachments.stream().map(this::attachment).toList());
        List<Map<String, Object>> checks = new ArrayList<>();
        for (TradeRuleCheck c : ruleChecks) {
            Map<String, Object> cm = Json.obj();
            cm.put("id", c.id);
            cm.put("tradeId", c.tradeId);
            cm.put("ruleId", c.ruleId);
            cm.put("passed", c.passed);
            PlaybookRule r = ruleRepo.findById(c.ruleId).orElse(null);
            if (r != null) {
                cm.put("rule", Json.obj(
                        "id", r.id,
                        "category", r.category,
                        "text", r.text,
                        "playbookId", r.playbookId));
            }
            checks.add(cm);
        }
        m.put("ruleChecks", checks);
        return m;
    }

    public Map<String, Object> execution(Execution e) {
        Map<String, Object> m = Json.obj();
        m.put("id", e.id);
        m.put("tradeId", e.tradeId);
        m.put("time", e.time.toString());
        m.put("side", e.side);
        m.put("price", e.price);
        m.put("quantity", e.quantity);
        m.put("kind", e.kind);
        m.put("note", e.note);
        return m;
    }

    public Map<String, Object> attachment(TradeAttachment a) {
        Map<String, Object> m = Json.obj();
        m.put("id", a.id);
        m.put("tradeId", a.tradeId);
        m.put("name", a.name);
        m.put("mimeType", a.mimeType);
        m.put("size", a.size);
        m.put("data", a.data);
        m.put("createdAt", a.createdAt.toString());
        return m;
    }

    /* -------------------------------- notes -------------------------------- */

    public Map<String, Object> note(NotebookNote n) {
        Map<String, Object> m = Json.obj();
        m.put("id", n.id);
        m.put("folderId", n.folderId);
        m.put("title", n.title);
        m.put("contentHtml", n.contentHtml);
        m.put("plain", n.plain);
        m.put("kind", n.kind);
        m.put("isFavorite", n.isFavorite);
        m.put("isTemplate", n.isTemplate);
        m.put("tradeId", n.tradeId);
        m.put("dayDate", n.dayDate);
        m.put("sessionLog", sessionLog(n.sessionLog));
        m.put("createdAt", n.createdAt.toString());
        m.put("updatedAt", n.updatedAt.toString());
        return m;
    }

    /** sessionLog JSON string → [{t, text}] (lenient parse). */
    public static List<Map<String, Object>> sessionLog(String raw) {
        try {
            var node = Json.M.readTree(raw == null ? "[]" : raw);
            if (node.isArray()) {
                return Json.M.convertValue(node, new TypeReference<List<Map<String, Object>>>() {});
            }
        } catch (Exception ignored) {
            /* lenient */
        }
        return new ArrayList<>();
    }

    public static Map<String, Object> folder(NotebookFolder f) {
        Map<String, Object> m = Json.obj();
        m.put("id", f.id);
        m.put("name", f.name);
        m.put("icon", f.icon);
        m.put("sortOrder", f.sortOrder);
        m.put("isSystem", f.isSystem);
        return m;
    }

    public static Map<String, Object> importTemplate(ImportTemplate t) {
        Map<String, Object> m = Json.obj();
        m.put("id", t.id);
        m.put("name", t.name);
        m.put("broker", t.broker);
        m.put("mapping", Json.readObject(t.mapping));
        m.put("createdAt", t.createdAt.toString());
        return m;
    }
}
