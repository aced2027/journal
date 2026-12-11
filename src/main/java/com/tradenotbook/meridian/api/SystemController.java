package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.layers.BackupService;
import com.tradenotbook.meridian.layers.Logs;
import com.tradenotbook.meridian.layers.Metrics;
import com.tradenotbook.meridian.layers.RateLimiter;
import com.tradenotbook.meridian.layers.TtlCache;
import com.tradenotbook.meridian.layers.UsageService;
import com.tradenotbook.meridian.support.Json;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * System Ops console APIs (port of src/app/api/system/*):
 *   GET /api/system/metrics — one snapshot of every live subsystem counter
 *   GET /api/system/logs   — recent structured logs (ring buffer)
 *   GET /api/system/backups?download=… — create/list database backups
 */
@RestController
@RequestMapping("/api/system")
public class SystemController {

    private static final Set<String> LOG_LEVELS = Set.of("debug", "info", "warn", "error");

    private final Metrics metrics;
    private final Logs logs;
    private final RateLimiter rateLimiter;
    private final UsageService usageService;
    private final BackupService backupService;

    public SystemController(Metrics metrics, Logs logs, RateLimiter rateLimiter,
                            UsageService usageService, BackupService backupService) {
        this.metrics = metrics;
        this.logs = logs;
        this.rateLimiter = rateLimiter;
        this.usageService = usageService;
        this.backupService = backupService;
    }

    /**
     * LAYERS 9/10/12 — one snapshot of every live subsystem counter for the
     * System Ops console: request metrics, rate-limit buckets, cache hit
     * rates and AI usage/cost.
     */
    @GetMapping("/metrics")
    public Map<String, Object> systemMetrics() {
        Map<String, Object> overall = metrics.overallMetrics();
        Map<String, Object> requests = Json.obj(
                "total", overall.get("total"),
                "errors", overall.get("errors"),
                "errorRate", overall.get("errorRate"),
                "inFlight", overall.get("inFlight"));

        Map<String, Object> out = Json.obj();
        out.put("uptimeSec", metrics.uptimeSec());
        out.put("startedAt", metrics.startedAtIso());
        out.put("version", "1.0.0");
        out.put("requests", requests);
        out.put("latency", overall.get("latency"));
        out.put("routes", metrics.routeMetrics());
        out.put("rateLimits", rateLimiter.rateLimitStats());
        out.put("caches", TtlCache.cacheStats());
        out.put("usage", usageService.usageAggregate());
        out.put("throttled", Json.obj("total429", overall.get("total429")));
        return out;
    }

    /** LAYER 12 — recent structured logs (ring buffer), filterable by level. */
    @GetMapping("/logs")
    public Map<String, Object> systemLogs(@RequestParam(name = "level", required = false) String level,
                                          @RequestParam(name = "limit", required = false) Integer limit) {
        String lvl = level != null && LOG_LEVELS.contains(level) ? level : null;
        int lim = limit == null ? 100 : limit;
        return Json.obj("logs", logs.recentLogs(lvl, lim));
    }

    /**
     * LAYER 13 — create and list database backups (SQLite VACUUM INTO
     * snapshots). Download is served inline for manual off-site copies.
     */
    @GetMapping("/backups")
    public ResponseEntity<?> backups(@RequestParam(name = "download", required = false) String download)
            throws Exception {
        if (download != null && !download.isBlank()) {
            java.nio.file.Path p = backupService.backupFilePath(download);
            if (p == null) return ResponseEntity.status(404).body(Map.of("error", "Backup file not found"));
            byte[] buf = Files.readAllBytes(p);
            return ResponseEntity.ok()
                    .header("Content-Type", "application/x-sqlite3")
                    .header("Content-Disposition", "attachment; filename=\"" + download + "\"")
                    .header("Cache-Control", "no-store")
                    .body(buf);
        }
        List<Map<String, Object>> backups = backupService.listBackups().stream()
                .map(r -> Json.obj(
                        "id", r.id,
                        "filename", r.filename,
                        "sizeBytes", r.sizeBytes,
                        "kind", "scheduled".equals(r.kind) ? "scheduled" : "manual",
                        "createdAt", r.createdAt.toString()))
                .toList();
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Json.obj("backups", backups));
    }

    @PostMapping("/backups")
    public ResponseEntity<Map<String, Object>> createBackup() throws Exception {
        BackupService.BackupResult result = backupService.createBackup("manual");
        backupService.pruneBackups(10);
        logs.log("info", "database backup created (VACUUM INTO snapshot)", null,
                "POST /api/system/backups", "POST", null, null, null,
                Json.obj("filename", result.record().filename, "sizeBytes", result.record().sizeBytes));
        Map<String, Object> backup = Json.obj(
                "id", result.record().id,
                "filename", result.record().filename,
                "sizeBytes", result.record().sizeBytes,
                "kind", "manual",
                "createdAt", result.record().createdAt.toString());
        return ResponseEntity.status(201)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(Json.obj("backup", backup));
    }
}
