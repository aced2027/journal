package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.TradeTag;
import com.tradenotbook.meridian.repo.TagRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Port of src/app/api/trades/bulk/route.ts. */
@RestController
@RequestMapping("/api/trades/bulk")
public class TradeBulkController {

    private final TradeRepo tradeRepo;
    private final TagRepo tagRepo;
    private final TradeTagRepo tradeTagRepo;

    public TradeBulkController(TradeRepo tradeRepo, TagRepo tagRepo, TradeTagRepo tradeTagRepo) {
        this.tradeRepo = tradeRepo;
        this.tagRepo = tagRepo;
        this.tradeTagRepo = tradeTagRepo;
    }

    @PostMapping
    @Transactional
    public Map<String, Object> bulk(@RequestBody Map<String, Object> body) {
        String action = String.valueOf(body.getOrDefault("action", ""));
        List<String> ids = Json.M.convertValue(body.getOrDefault("ids", List.of()),
                new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                });
        if (!List.of("assign-strategy", "add-tag", "remove-tag").contains(action) || ids.isEmpty()) {
            throw ApiException.badRequest("Invalid bulk payload");
        }
        String playbookId = body.get("playbookId") == null ? null : String.valueOf(body.get("playbookId"));
        String tagId = body.get("tagId") == null ? null : String.valueOf(body.get("tagId"));

        if ("assign-strategy".equals(action)) {
            long updated = 0;
            for (String id : ids) {
                var t = tradeRepo.findById(id).orElse(null);
                if (t != null) {
                    t.playbookId = playbookId == null || "null".equals(playbookId) ? null : playbookId;
                    tradeRepo.save(t);
                    updated++;
                }
            }
            return Map.of("updated", updated);
        }

        if (tagId == null) throw ApiException.badRequest("tagId required");
        if (tagRepo.findById(tagId).isEmpty()) throw ApiException.notFound("Tag not found");

        if ("remove-tag".equals(action)) {
            long updated = tradeTagRepo.deleteByTradeIdInAndTagId(ids, tagId);
            return Map.of("updated", updated);
        }

        Set<String> existing = new HashSet<>(tradeTagRepo.findByTradeIdIn(ids).stream()
                .filter(l -> tagId.equals(l.tagId))
                .map(l -> l.tradeId)
                .toList());
        long created = 0;
        for (String id : ids) {
            if (!existing.contains(id)) {
                tradeTagRepo.save(new TradeTag(id, tagId));
                created++;
            }
        }
        return Map.of("updated", created);
    }
}
