package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.repo.NotebookNoteRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Port of src/app/api/day-view/route.ts — server-computed 7-day rolling
 * window used by the client for automatic midnight rollover detection
 * (client cross-checks this on focus/interval).
 */
@RestController
@RequestMapping("/api/day-view")
public class DayViewController {

    private final TradeRepo tradeRepo;
    private final NotebookNoteRepo noteRepo;

    public DayViewController(TradeRepo tradeRepo, NotebookNoteRepo noteRepo) {
        this.tradeRepo = tradeRepo;
        this.noteRepo = noteRepo;
    }

    @GetMapping
    public Map<String, Object> dayView(@RequestParam(name = "tz", required = false) String tzParam) {
        ZoneId tz;
        try {
            tz = ZoneId.of(tzParam == null || tzParam.isBlank() ? "America/New_York" : tzParam);
        } catch (Exception e) {
            tz = ZoneId.of("America/New_York");
        }

        String today = LocalDate.now(tz).toString();
        // 7 unique day keys anchored at today, strictly ascending
        Set<String> uniqueSet = new java.util.TreeSet<>();
        uniqueSet.add(today);
        for (int i = 6; i >= 0; i--) {
            uniqueSet.add(LocalDate.now(tz).minusDays(i).toString());
        }
        List<String> unique = new ArrayList<>(uniqueSet);
        if (unique.size() > 7) unique = unique.subList(unique.size() - 7, unique.size());

        // tz slack: look back 36h before the first window day
        Instant since = Instant.parse(unique.get(0) + "T00:00:00Z").minusSeconds(36 * 3600L);
        List<Trade> trades = tradeRepo.findByEntryTimeGreaterThanEqualOrderByEntryTimeAsc(since);
        Set<String> noteDays = new HashSet<>();
        for (var n : noteRepo.findByDayDateIn(unique)) {
            if (n.dayDate != null) noteDays.add(n.dayDate);
        }

        List<Map<String, Object>> days = new ArrayList<>();
        for (String dayKey : unique) {
            double netPnl = 0;
            int count = 0;
            for (Trade t : trades) {
                String day = t.entryTime.atZone(tz).toLocalDate().toString();
                if (!dayKey.equals(day)) continue;
                count++;
                if (t.exitPrice == null) continue;
                int dir = "LONG".equals(t.side) ? 1 : -1;
                double gross = (t.exitPrice - t.entryPrice) * dir * t.quantity * t.multiplier;
                netPnl += gross - (t.commission + t.fees + t.swap);
            }
            Map<String, Object> day = Json.obj();
            day.put("dayKey", dayKey);
            day.put("trades", count);
            day.put("netPnl", Math.round(netPnl * 100) / 100.0);
            day.put("hasNote", noteDays.contains(dayKey));
            days.add(day);
        }

        Map<String, Object> out = Json.obj();
        out.put("today", today);
        out.put("timezone", tz.getId());
        out.put("serverTime", Instant.now().toString());
        out.put("days", days);
        return out;
    }
}
