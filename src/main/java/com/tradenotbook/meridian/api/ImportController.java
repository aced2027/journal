package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.svc.ImportService;
import com.tradenotbook.meridian.support.Json;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/import/route.ts. */
@RestController
@RequestMapping("/api/import")
public class ImportController {

    private final ImportService importService;

    public ImportController(ImportService importService) {
        this.importService = importService;
    }

    @PostMapping
    public Map<String, Object> importRows(@RequestBody Map<String, Object> body) {
        ImportService.Result r = importService.importRows(body);
        return Json.obj("imported", r.imported(), "skipped", r.skipped(), "batchId", r.batchId());
    }

    @DeleteMapping
    public Map<String, Object> undo(@RequestParam(required = false) String batchId) {
        if (batchId == null || batchId.isBlank()) throw ApiException.badRequest("batchId required");
        return importService.deleteBatch(batchId);
    }
}
