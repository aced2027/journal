package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.Account;
import com.tradenotbook.meridian.repo.AccountRepo;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.svc.Serializers;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Port of src/app/api/accounts/route.ts. */
@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountRepo accountRepo;
    private final TradeRepo tradeRepo;
    private final ExecutionRepo executionRepo;
    private final TradeTagRepo tradeTagRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final Serializers serializers;

    public AccountController(AccountRepo accountRepo, TradeRepo tradeRepo, ExecutionRepo executionRepo,
                             TradeTagRepo tradeTagRepo, TradeAttachmentRepo attachmentRepo,
                             TradeRuleCheckRepo ruleCheckRepo, Serializers serializers) {
        this.accountRepo = accountRepo;
        this.tradeRepo = tradeRepo;
        this.executionRepo = executionRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.serializers = serializers;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return accountRepo.findAllByOrderByCreatedAtAsc().stream().map(serializers::account).toList();
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        String name = String.valueOf(body.getOrDefault("name", ""));
        String broker = String.valueOf(body.getOrDefault("broker", ""));
        Object balanceRaw = body.get("startingBalance");
        if (name.isBlank() || name.length() > 80 || broker.length() > 80
                || !(balanceRaw instanceof Number n) || n.doubleValue() < 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid account payload"));
        }
        if (accountRepo.findFirstByName(name).isPresent()) {
            return ResponseEntity.status(409).body(Map.of("error", "An account with this name already exists"));
        }
        Account account = accountRepo.save(new Account(name, broker, n.doubleValue()));
        return ResponseEntity.ok(serializers.account(account));
    }

    @PatchMapping
    @Transactional
    public Map<String, Object> patch(@RequestParam(required = false) String id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        if (id == null || id.isBlank()) throw ApiException.badRequest("id required");
        Account account = accountRepo.findById(id).orElse(null);
        if (account == null) throw ApiException.notFound("Account not found");
        if (body == null) return Map.of("ok", true);

        if (body.get("name") instanceof String name && !name.trim().isBlank()) account.name = name.trim();
        if (body.get("broker") instanceof String broker) account.broker = broker;
        if (body.get("startingBalance") instanceof Number n && n.doubleValue() >= 0) {
            account.startingBalance = n.doubleValue();
        }
        accountRepo.save(account);
        return Map.of("ok", true);
    }

    @DeleteMapping
    @Transactional
    public Map<String, Object> delete(@RequestParam(required = false) String id) {
        if (id == null || id.isBlank()) throw ApiException.badRequest("id required");
        Account account = accountRepo.findById(id).orElse(null);
        if (account == null) throw ApiException.notFound("Account not found");
        long count = tradeRepo.countByAccountId(id);
        // cascade: trades and their children (Prisma onDelete: Cascade equivalent)
        for (var t : tradeRepo.findAll()) {
            if (id.equals(t.accountId)) {
                executionRepo.deleteByTradeId(t.id);
                tradeTagRepo.deleteByTradeId(t.id);
                attachmentRepo.deleteByTradeId(t.id);
                ruleCheckRepo.deleteByTradeId(t.id);
                tradeRepo.deleteById(t.id);
            }
        }
        accountRepo.deleteById(id);
        return Map.of("ok", true, "deletedTrades", count);
    }
}
