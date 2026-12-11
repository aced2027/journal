package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.WorkspaceKV;
import com.tradenotbook.meridian.repo.AccountRepo;
import com.tradenotbook.meridian.repo.ImportTemplateRepo;
import com.tradenotbook.meridian.repo.NotebookFolderRepo;
import com.tradenotbook.meridian.repo.NotebookNoteRepo;
import com.tradenotbook.meridian.repo.PlaybookRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TagRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.WorkspaceKVRepo;
import com.tradenotbook.meridian.svc.Serializers;
import com.tradenotbook.meridian.support.Json;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/bootstrap/route.ts — one call that loads the whole workspace. */
@RestController
@RequestMapping("/api/bootstrap")
public class BootstrapController {

    private final AccountRepo accountRepo;
    private final TradeRepo tradeRepo;
    private final PlaybookRepo playbookRepo;
    private final PlaybookRuleRepo ruleRepo;
    private final TagRepo tagRepo;
    private final NotebookFolderRepo folderRepo;
    private final NotebookNoteRepo noteRepo;
    private final ImportTemplateRepo templateRepo;
    private final WorkspaceKVRepo kvRepo;
    private final Serializers serializers;

    public BootstrapController(AccountRepo accountRepo, TradeRepo tradeRepo, PlaybookRepo playbookRepo,
                               PlaybookRuleRepo ruleRepo, TagRepo tagRepo, NotebookFolderRepo folderRepo,
                               NotebookNoteRepo noteRepo, ImportTemplateRepo templateRepo,
                               WorkspaceKVRepo kvRepo, Serializers serializers) {
        this.accountRepo = accountRepo;
        this.tradeRepo = tradeRepo;
        this.playbookRepo = playbookRepo;
        this.ruleRepo = ruleRepo;
        this.tagRepo = tagRepo;
        this.folderRepo = folderRepo;
        this.noteRepo = noteRepo;
        this.templateRepo = templateRepo;
        this.kvRepo = kvRepo;
        this.serializers = serializers;
    }

    @GetMapping
    @Transactional
    public Map<String, Object> bootstrap() {
        // settings: defaults merged with stored value
        Map<String, Object> settings = Json.obj();
        settings.put("timezone", "America/New_York");
        settings.put("revengeTradeWindowMin", 30);
        settings.put("maxTradesPerDay", 4);
        settings.put("defaultAccountId", null);
        settings.put("weeklyReviewDay", "Sunday");
        settings.put("checklist", java.util.List.of());
        WorkspaceKV kv = kvRepo.findById("settings").orElse(null);
        if (kv != null) {
            settings.putAll(Json.readObject(kv.value));
        }

        Map<String, Object> payload = Json.obj();
        payload.put("accounts", accountRepo.findAllByOrderByCreatedAtAsc().stream().map(serializers::account).toList());
        payload.put("trades", tradeRepo.findAllByOrderByEntryTimeDesc().stream().map(serializers::serialized).toList());
        payload.put("playbooks", playbookRepo.findAllByOrderByCreatedAtAsc().stream()
                .map(p -> serializers.playbook(p, ruleRepo.findByPlaybookIdOrderBySortOrderAsc(p.id))).toList());
        payload.put("tags", tagRepo.findAllByOrderByNameAsc().stream().map(serializers::tag).toList());
        payload.put("folders", folderRepo.findAllByOrderBySortOrderAsc().stream().map(Serializers::folder).toList());
        payload.put("notes", noteRepo.findAllByOrderByUpdatedAtDesc().stream().map(serializers::note).toList());
        payload.put("importTemplates", templateRepo.findAllByOrderByCreatedAtDesc().stream()
                .map(Serializers::importTemplate).toList());
        payload.put("settings", settings);
        return payload;
    }
}
