package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.TradeRuleCheck;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/rule-checks/route.ts — toggle a strategy rule check for a trade. */
@RestController
@RequestMapping("/api/rule-checks")
public class RuleCheckController {

    private final TradeRuleCheckRepo repo;

    public RuleCheckController(TradeRuleCheckRepo repo) {
        this.repo = repo;
    }

    @PostMapping
    @Transactional
    public Map<String, Object> toggle(@RequestBody Map<String, Object> body) {
        String id = body.get("id") == null ? "" : String.valueOf(body.get("id"));
        Object passed = body.get("passed");
        if (id.isBlank() || !(passed instanceof Boolean)) {
            throw ApiException.badRequest("Invalid payload");
        }
        TradeRuleCheck check = repo.findById(id).orElse(null);
        if (check == null) throw ApiException.notFound("Rule check not found");
        check.passed = (Boolean) passed;
        repo.save(check);
        return Map.of("ok", true);
    }
}
