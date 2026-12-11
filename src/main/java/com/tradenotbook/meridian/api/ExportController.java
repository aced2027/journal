package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.repo.AccountRepo;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.ImportTemplateRepo;
import com.tradenotbook.meridian.repo.NotebookFolderRepo;
import com.tradenotbook.meridian.repo.NotebookNoteRepo;
import com.tradenotbook.meridian.repo.PlaybookRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TagRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.WorkspaceKVRepo;
import com.tradenotbook.meridian.svc.Serializers;
import com.tradenotbook.meridian.support.Json;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Port of src/app/api/export/route.ts — Read-Only Review Bundle (full workspace JSON snapshot). */
@RestController
@RequestMapping("/api/export")
public class ExportController {

    private final AccountRepo accountRepo;
    private final TradeRepo tradeRepo;
    private final PlaybookRepo playbookRepo;
    private final PlaybookRuleRepo ruleRepo;
    private final TagRepo tagRepo;
    private final NotebookFolderRepo folderRepo;
    private final NotebookNoteRepo noteRepo;
    private final ImportTemplateRepo templateRepo;
    private final WorkspaceKVRepo kvRepo;
    private final ExecutionRepo executionRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final Serializers serializers;

    public ExportController(AccountRepo accountRepo, TradeRepo tradeRepo, PlaybookRepo playbookRepo,
                            PlaybookRuleRepo ruleRepo, TagRepo tagRepo, NotebookFolderRepo folderRepo,
                            NotebookNoteRepo noteRepo, ImportTemplateRepo templateRepo, WorkspaceKVRepo kvRepo,
                            ExecutionRepo executionRepo, TradeAttachmentRepo attachmentRepo,
                            TradeRuleCheckRepo ruleCheckRepo, Serializers serializers) {
        this.accountRepo = accountRepo;
        this.tradeRepo = tradeRepo;
        this.playbookRepo = playbookRepo;
        this.ruleRepo = ruleRepo;
        this.tagRepo = tagRepo;
        this.folderRepo = folderRepo;
        this.noteRepo = noteRepo;
        this.templateRepo = templateRepo;
        this.kvRepo = kvRepo;
        this.executionRepo = executionRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.serializers = serializers;
    }

    @GetMapping
    @Transactional
    public ResponseEntity<String> export() {
        var accounts = accountRepo.findAll();
        var trades = tradeRepo.findAllByOrderByEntryTimeAsc();
        var playbooks = playbookRepo.findAll();
        var tags = tagRepo.findAll();
        var folders = folderRepo.findAll();
        var notes = noteRepo.findAllByOrderByUpdatedAtDesc();
        var importTemplates = templateRepo.findAll();
        var settingsKv = kvRepo.findById("settings").orElse(null);
        var batches = kvRepo.findByKeyStartsWith("import-batch:");

        Object settings = settingsKv == null ? null : Json.readObject(settingsKv.value);

        // strip heavy base64 attachments (keep metadata) for a lean review bundle
        List<Map<String, Object>> leanTrades = new ArrayList<>();
        for (Trade t : trades) {
            leanTrades.add(leanTrade(t));
        }

        Map<String, Object> notebook = Json.obj();
        notebook.put("folders", folders);
        notebook.put("notes", notes);

        Map<String, Object> meta = Json.obj();
        meta.put("app", "TradeNotBook");
        meta.put("kind", "read-only-review-bundle");
        meta.put("generatedAt", Instant.now().toString());
        meta.put("schemaVersion", 1);
        meta.put("counts", Json.obj(
                "accounts", accounts.size(),
                "trades", trades.size(),
                "playbooks", playbooks.size(),
                "notes", notes.size()));

        Map<String, Object> bundle = Json.obj();
        bundle.put("meta", meta);
        bundle.put("settings", settings);
        bundle.put("accounts", accounts);
        bundle.put("trades", leanTrades);
        bundle.put("playbooks", playbooks.stream()
                .map(p -> serializers.playbook(p, ruleRepo.findByPlaybookIdOrderBySortOrderAsc(p.id)))
                .toList());
        bundle.put("tags", tags);
        bundle.put("notebook", notebook);
        bundle.put("importTemplates", importTemplates);
        bundle.put("importBatches", batches.stream()
                .map(b -> Json.obj("key", b.key, "value", Json.readObject(b.value)))
                .toList());

        String filename = "meridian-desk-review-bundle-" + Instant.now().toString().substring(0, 10) + ".json";
        String body;
        try {
            // JSON.stringify(x, null, 2)-compatible pretty printing ("key": value)
            com.fasterxml.jackson.core.util.DefaultPrettyPrinter printer =
                    new JsonStringifyPrinter();
            printer.indentArraysWith(new com.fasterxml.jackson.core.util.DefaultIndenter());
            printer.indentObjectsWith(new com.fasterxml.jackson.core.util.DefaultIndenter());
            body = Json.M.writer(printer).writeValueAsString(bundle);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    /** pretty printer matching JSON.stringify(x, null, 2) spacing. */
    static final class JsonStringifyPrinter extends com.fasterxml.jackson.core.util.DefaultPrettyPrinter {
        @Override
        public void writeObjectFieldValueSeparator(com.fasterxml.jackson.core.JsonGenerator g) throws java.io.IOException {
            g.writeRaw(": ");
        }

        @Override
        public DefaultPrettyPrinter createInstance() {
            return new JsonStringifyPrinter();
        }
    }

    /** lean trade snapshot: attachments metadata-only, mistakes parsed. */
    private Map<String, Object> leanTrade(Trade t) {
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
        m.put("updatedAt", t.updatedAt.toString());
        m.put("executions", executionRepo.findByTradeIdOrderByTimeAsc(t.id));
        m.put("attachments", attachmentRepo.findByTradeIdOrderByCreatedAtAsc(t.id).stream()
                .map(a -> Json.obj("id", a.id, "name", a.name, "mimeType", a.mimeType, "size", a.size))
                .toList());
        m.put("ruleChecks", ruleCheckRepo.findByTradeId(t.id));
        return m;
    }
}
