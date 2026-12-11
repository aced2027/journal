package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.svc.TradeAiService;
import com.tradenotbook.meridian.support.Json;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/reports/trade-ai/route.ts. */
@RestController
@RequestMapping("/api/reports/trade-ai")
public class TradeAiController {

    private final TradeAiService aiService;

    public TradeAiController(TradeAiService aiService) {
        this.aiService = aiService;
    }

    /**
     * Body is taken as a raw string (like Next's req.json()) so the endpoint
     * is lenient about the request Content-Type, exactly as the original.
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> report(@RequestBody(required = false) String rawBody,
                                                      HttpServletRequest req) {
        Map<String, Object> body = rawBody == null || rawBody.isBlank()
                ? Map.of()
                : Json.readObject(rawBody);
        String requestId = String.valueOf(req.getAttribute("api.requestId"));
        TradeAiService.AiOutcome outcome = aiService.report(body, requestId == null ? "-" : requestId);
        return ResponseEntity.status(outcome.status())
                .header("X-Cache", outcome.cacheHeader())
                .body(outcome.payload() == null ? Json.obj() : outcome.payload());
    }
}
