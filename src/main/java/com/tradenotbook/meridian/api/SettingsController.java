package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.WorkspaceKV;
import com.tradenotbook.meridian.repo.WorkspaceKVRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Port of src/app/api/settings/route.ts. */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final WorkspaceKVRepo kvRepo;

    public SettingsController(WorkspaceKVRepo kvRepo) {
        this.kvRepo = kvRepo;
    }

    @PutMapping
    @Transactional
    public Map<String, Object> put(@RequestBody Map<String, Object> body) {
        Object tz = body.get("timezone");
        Object window = body.get("revengeTradeWindowMin");
        Object maxTrades = body.get("maxTradesPerDay");
        Object reviewDay = body.get("weeklyReviewDay");
        Object checklist = body.get("checklist");

        boolean valid = tz instanceof String
                && window instanceof Number w && w.intValue() >= 0 && w.intValue() <= 1440
                && maxTrades instanceof Number m && m.intValue() >= 1 && m.intValue() <= 100
                && reviewDay instanceof String
                && checklist instanceof List<?> cl && cl.size() <= 20;
        if (valid) {
            for (Object c : (List<?>) checklist) {
                if (!(c instanceof String s) || s.length() > 200) {
                    valid = false;
                    break;
                }
            }
        }
        if (!valid) throw ApiException.badRequest("Invalid settings payload");

        Map<String, Object> value = Json.obj();
        value.put("timezone", tz);
        value.put("revengeTradeWindowMin", ((Number) window).intValue());
        value.put("maxTradesPerDay", ((Number) maxTrades).intValue());
        value.put("defaultAccountId", body.get("defaultAccountId"));
        value.put("weeklyReviewDay", reviewDay);
        List<String> checklistOut = new ArrayList<>();
        for (Object c : (List<?>) checklist) checklistOut.add(String.valueOf(c));
        value.put("checklist", checklistOut);

        WorkspaceKV kv = kvRepo.findById("settings").orElse(null);
        if (kv == null) {
            kv = new WorkspaceKV();
            kv.key = "settings";
        }
        kv.value = Json.write(value);
        kvRepo.save(kv);
        return Map.of("ok", true);
    }
}
