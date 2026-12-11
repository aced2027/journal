package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.layers.Metrics;
import com.tradenotbook.meridian.support.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * LAYER 11 — health check for the load balancer / uptime monitor (port of
 * src/app/api/health/route.ts). Liveness + readiness in one: process up,
 * database reachable. Deliberately not wrapped by the API guard.
 */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final JdbcTemplate jdbc;
    private final Metrics metrics;
    private final String version;

    public HealthController(JdbcTemplate jdbc, Metrics metrics,
                            @Value("${app.version:1.0.0}") String version) {
        this.jdbc = jdbc;
        this.metrics = metrics;
        this.version = version;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbOk;
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            dbOk = true;
        } catch (Exception e) {
            dbOk = false;
        }
        long memoryMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);

        Map<String, Object> body = Json.obj();
        body.put("status", dbOk ? "ok" : "degraded");
        body.put("db", dbOk ? "ok" : "down");
        body.put("uptimeSec", metrics.uptimeSec());
        body.put("version", version);
        body.put("memoryMb", memoryMb);
        body.put("checkedAt", Instant.now().toString());
        return ResponseEntity.status(dbOk ? 200 : 503)
                .header("Cache-Control", "no-store")
                .body(body);
    }
}
