package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.svc.Serializers;
import com.tradenotbook.meridian.svc.TradeService;
import com.tradenotbook.meridian.support.Json;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Port of src/app/api/trades/route.ts. */
@RestController
@RequestMapping("/api/trades")
public class TradeController {

    private final TradeRepo tradeRepo;
    private final ExecutionRepo executionRepo;
    private final TradeTagRepo tradeTagRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final TradeService tradeService;
    private final Serializers serializers;

    public TradeController(TradeRepo tradeRepo, ExecutionRepo executionRepo, TradeTagRepo tradeTagRepo,
                           TradeAttachmentRepo attachmentRepo, TradeRuleCheckRepo ruleCheckRepo,
                           TradeService tradeService, Serializers serializers) {
        this.tradeRepo = tradeRepo;
        this.executionRepo = executionRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.tradeService = tradeService;
        this.serializers = serializers;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return tradeRepo.findAllByOrderByEntryTimeDesc().stream()
                .map(serializers::serialized)
                .toList();
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        TradeService.Input input = TradeService.parseAndValidate(body);

        // validate uploaded images (magic bytes) — seeded /seed/*.png paths are allowed
        for (TradeService.AttachmentIn a : input.attachments) {
            if (a.data().startsWith("data:")) {
                String reason = TradeService.validateImageDataUrl(a.data());
                if (reason != null) {
                    return ResponseEntity.badRequest().body(Map.of("error", "Attachment \"" + a.name() + "\": " + reason));
                }
            }
        }
        if (input.attachments.size() > 5) {
            return ResponseEntity.badRequest().body(Map.of("error", "Maximum 5 chart screenshots per trade"));
        }
        if (input.exitPrice != null && input.exitTime == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Exit time required when exit price is set"));
        }
        if (input.exitTime != null && input.exitPrice == null && "CLOSED".equals(input.status)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Exit price required for a closed trade"));
        }

        Map<String, Object> result = input.id != null && !input.id.isBlank()
                ? tradeService.updateFromInput(input.id, input)
                : tradeService.createFromInput(input);
        return ResponseEntity.ok(result);
    }

    @DeleteMapping
    @Transactional
    public Map<String, Object> delete(@RequestBody Map<String, Object> body) {
        List<String> ids = body == null ? List.of()
                : Json.M.convertValue(body.getOrDefault("ids", List.of()),
                new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                });
        if (ids.isEmpty()) throw ApiException.badRequest("ids required");
        long deleted = 0;
        for (String id : ids) {
            if (tradeRepo.existsById(id)) {
                deleteTradeCascade(id);
                deleted++;
            }
        }
        return Map.of("deleted", deleted);
    }

    /** cascade delete of a trade's children (Prisma onDelete: Cascade equivalent). */
    private void deleteTradeCascade(String id) {
        executionRepo.deleteByTradeId(id);
        tradeTagRepo.deleteByTradeId(id);
        attachmentRepo.deleteByTradeId(id);
        ruleCheckRepo.deleteByTradeId(id);
        tradeRepo.deleteById(id);
    }
}
