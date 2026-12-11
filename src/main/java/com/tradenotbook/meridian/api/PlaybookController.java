package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.Playbook;
import com.tradenotbook.meridian.domain.PlaybookRule;
import com.tradenotbook.meridian.repo.PlaybookRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.svc.Serializers;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Port of src/app/api/playbooks/route.ts. */
@RestController
@RequestMapping("/api/playbooks")
public class PlaybookController {

    private static final Set<String> RULE_CATEGORIES = Set.of(
            "Market Context", "Entry Triggers", "Risk & Sizing", "Trade Management & Exit");

    private final PlaybookRepo playbookRepo;
    private final PlaybookRuleRepo ruleRepo;
    private final TradeRepo tradeRepo;
    private final Serializers serializers;

    public PlaybookController(PlaybookRepo playbookRepo, PlaybookRuleRepo ruleRepo, TradeRepo tradeRepo,
                              Serializers serializers) {
        this.playbookRepo = playbookRepo;
        this.ruleRepo = ruleRepo;
        this.tradeRepo = tradeRepo;
        this.serializers = serializers;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return playbookRepo.findAllByOrderByCreatedAtAsc().stream()
                .map(p -> serializers.playbook(p, ruleRepo.findByPlaybookIdOrderBySortOrderAsc(p.id)))
                .toList();
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        String name = String.valueOf(body.getOrDefault("name", ""));
        String description = String.valueOf(body.getOrDefault("description", ""));
        String setup = String.valueOf(body.getOrDefault("setup", ""));
        String instruments = String.valueOf(body.getOrDefault("instruments", ""));
        String timeframes = String.valueOf(body.getOrDefault("timeframes", ""));
        String sessions = String.valueOf(body.getOrDefault("sessions", ""));
        Object riskRaw = body.get("riskPerTrade");
        String category = String.valueOf(body.getOrDefault("category", ""));

        List<Map<String, Object>> issues = new ArrayList<>();
        if (name.isBlank() || name.length() > 80) issues.add(Map.of("path", "name", "message", "1-80 chars required"));
        if (description.length() > 2000) issues.add(Map.of("path", "description", "message", "max 2000 chars"));
        if (setup.length() > 1000) issues.add(Map.of("path", "setup", "message", "max 1000 chars"));
        if (instruments.length() > 300) issues.add(Map.of("path", "instruments", "message", "max 300 chars"));
        if (timeframes.length() > 200) issues.add(Map.of("path", "timeframes", "message", "max 200 chars"));
        if (sessions.length() > 300) issues.add(Map.of("path", "sessions", "message", "max 300 chars"));
        if (!(riskRaw instanceof Number risk) || risk.doubleValue() < 0 || risk.doubleValue() > 100) {
            issues.add(Map.of("path", "riskPerTrade", "message", "0-100 required"));
        }
        if (category.length() > 60) issues.add(Map.of("path", "category", "message", "max 60 chars"));

        List<Map<String, Object>> rulesRaw = body.get("rules") instanceof List<?> l
                ? (List<Map<String, Object>>) (List<?>) l : List.of();
        if (rulesRaw.size() > 24) issues.add(Map.of("path", "rules", "message", "max 24 rules"));
        for (Map<String, Object> r : rulesRaw) {
            String rc = String.valueOf(r.getOrDefault("category", ""));
            String rt = String.valueOf(r.getOrDefault("text", ""));
            if (!RULE_CATEGORIES.contains(rc)) {
                issues.add(Map.of("path", "rules", "message", "unknown rule category: " + rc));
                break;
            }
            if (rt.isBlank() || rt.length() > 400) {
                issues.add(Map.of("path", "rules", "message", "rule text 1-400 chars required"));
                break;
            }
        }
        if (!issues.isEmpty()) {
            Map<String, Object> err = com.tradenotbook.meridian.support.Json.obj();
            err.put("error", "Invalid playbook payload");
            err.put("details", issues.size() > 5 ? issues.subList(0, 5) : issues);
            return ResponseEntity.badRequest().body(err);
        }

        String id = body.get("id") == null ? null : String.valueOf(body.get("id"));
        String playbookId;
        if (id != null && !id.isBlank()) {
            Playbook existing = playbookRepo.findById(id).orElse(null);
            if (existing == null) return ResponseEntity.status(404).body(Map.of("error", "Playbook not found"));
            ruleRepo.deleteByPlaybookId(id);
            existing.name = name;
            existing.description = description;
            existing.setup = setup;
            existing.instruments = instruments;
            existing.timeframes = timeframes;
            existing.sessions = sessions;
            existing.riskPerTrade = riskRaw instanceof Number rn ? rn.doubleValue() : existing.riskPerTrade;
            existing.category = category;
            playbookRepo.save(existing);
            playbookId = id;
        } else {
            if (playbookRepo.findFirstByName(name).isPresent()) {
                return ResponseEntity.status(409).body(Map.of("error", "A playbook with this name already exists"));
            }
            Playbook created = playbookRepo.save(new Playbook(name, description, setup, instruments, timeframes,
                    sessions, ((Number) riskRaw).doubleValue(), category));
            playbookId = created.id;
        }

        int order = 0;
        for (Map<String, Object> r : rulesRaw) {
            PlaybookRule pr = new PlaybookRule();
            pr.playbookId = playbookId;
            pr.category = String.valueOf(r.get("category"));
            pr.text = String.valueOf(r.get("text"));
            pr.sortOrder = order++;
            ruleRepo.save(pr);
        }

        Playbook full = playbookRepo.findById(playbookId).orElseThrow();
        return ResponseEntity.ok(serializers.playbook(full, ruleRepo.findByPlaybookIdOrderBySortOrderAsc(playbookId)));
    }

    @DeleteMapping
    @Transactional
    public Map<String, Object> delete(@RequestParam(required = false) String id) {
        if (id == null || id.isBlank()) throw ApiException.badRequest("id required");
        Playbook playbook = playbookRepo.findById(id).orElse(null);
        if (playbook == null) throw ApiException.notFound("Playbook not found");
        // trades referencing it keep running, with no strategy (onDelete: SetNull equivalent)
        for (var t : tradeRepo.findAll()) {
            if (id.equals(t.playbookId)) {
                t.playbookId = null;
                tradeRepo.save(t);
            }
        }
        ruleRepo.deleteByPlaybookId(id);
        playbookRepo.deleteById(id);
        return Map.of("ok", true);
    }
}
