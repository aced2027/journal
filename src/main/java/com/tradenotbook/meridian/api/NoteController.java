package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.NotebookNote;
import com.tradenotbook.meridian.repo.NotebookNoteRepo;
import com.tradenotbook.meridian.svc.Serializers;
import com.tradenotbook.meridian.support.Json;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Port of src/app/api/notes/route.ts. */
@RestController
@RequestMapping("/api/notes")
public class NoteController {

    private static final Set<String> KINDS = Set.of("note", "daily", "trade", "session", "recap");

    private final NotebookNoteRepo noteRepo;
    private final Serializers serializers;

    public NoteController(NotebookNoteRepo noteRepo, Serializers serializers) {
        this.noteRepo = noteRepo;
        this.serializers = serializers;
    }

    @GetMapping
    public List<NotebookNote> list() {
        // raw rows, exactly like the original route (sessionLog stays a JSON string)
        return noteRepo.findAllByOrderByUpdatedAtDesc();
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        String title = String.valueOf(body.getOrDefault("title", ""));
        String contentHtml = String.valueOf(body.getOrDefault("contentHtml", ""));
        String kind = body.get("kind") == null ? "note" : String.valueOf(body.get("kind"));
        String id = body.get("id") == null ? null : String.valueOf(body.get("id"));
        String folderId = body.get("folderId") == null ? null : String.valueOf(body.get("folderId"));
        String tradeId = body.get("tradeId") == null ? null : String.valueOf(body.get("tradeId"));
        String dayDate = body.get("dayDate") == null ? null : String.valueOf(body.get("dayDate"));

        List<String> issues = new ArrayList<>();
        if (title.isBlank() || title.length() > 200) issues.add("title 1-200 chars required");
        if (contentHtml.length() > 200_000) issues.add("contentHtml max 200000 chars");
        if (!KINDS.contains(kind)) issues.add("unknown kind: " + kind);
        if (issues.isEmpty() && body.get("plain") instanceof String p && p.length() > 40_000) {
            issues.add("plain max 40000 chars");
        }
        if (!issues.isEmpty()) {
            Map<String, Object> err = Json.obj();
            err.put("error", "Invalid note payload");
            err.put("details", issues);
            return ResponseEntity.badRequest().body(err);
        }

        // uniqueness: one daily journal note per day
        if ("daily".equals(kind) && dayDate != null) {
            NotebookNote existing = noteRepo.findFirstByKindAndDayDateAndIdNot("daily", dayDate, id == null ? "" : id)
                    .orElse(null);
            if (existing != null && !existing.id.equals(id)) {
                return ResponseEntity.status(409).body(Map.of("error", "A daily journal note already exists for this day"));
            }
        }

        List<Map<String, Object>> sessionLog =
                body.get("sessionLog") instanceof List<?> sl ? (List<Map<String, Object>>) (List<?>) sl : List.of();
        for (Map<String, Object> entry : sessionLog) {
            String t = String.valueOf(entry.getOrDefault("t", ""));
            String text = String.valueOf(entry.getOrDefault("text", ""));
            if (t.length() > 10) return ResponseEntity.badRequest().body(Map.of("error", "Invalid note payload"));
            if (text.length() > 2000) return ResponseEntity.badRequest().body(Map.of("error", "Invalid note payload"));
        }

        NotebookNote note = id != null && !id.isBlank() ? noteRepo.findById(id).orElse(null) : null;
        boolean created = note == null;
        if (created) {
            note = new NotebookNote();
            note.createdAt = Instant.now();
        }
        note.folderId = folderId == null || "null".equals(folderId) ? null : folderId;
        note.title = title;
        note.contentHtml = contentHtml;
        note.plain = body.get("plain") == null ? "" : String.valueOf(body.get("plain"));
        note.kind = kind;
        note.isFavorite = Boolean.TRUE.equals(body.get("isFavorite"));
        note.isTemplate = Boolean.TRUE.equals(body.get("isTemplate"));
        note.tradeId = tradeId == null || "null".equals(tradeId) ? null : tradeId;
        note.dayDate = dayDate == null || "null".equals(dayDate) ? null : dayDate;
        note.sessionLog = Json.write(sessionLog);
        note.updatedAt = Instant.now();
        noteRepo.save(note);

        return ResponseEntity.ok(serializers.note(note));
    }

    @DeleteMapping
    @Transactional
    public Map<String, Object> delete(@RequestParam(required = false) String id,
                                       @RequestParam(required = false) String ids) {
        if (id != null && !id.isBlank()) {
            noteRepo.deleteById(id);
            return Map.of("ok", true, "deleted", 1);
        }
        if (ids != null && !ids.isBlank()) {
            List<String> list = new ArrayList<>();
            for (String x : ids.split(",")) {
                if (!x.trim().isEmpty()) list.add(x.trim());
            }
            if (list.isEmpty()) throw ApiException.badRequest("ids required");
            if (list.size() > 500) throw ApiException.badRequest("Bulk delete limited to 500 notes per request");
            long deleted = 0;
            for (String noteId : list) {
                if (noteRepo.existsById(noteId)) {
                    noteRepo.deleteById(noteId);
                    deleted++;
                }
            }
            return Map.of("ok", true, "deleted", deleted);
        }
        throw ApiException.badRequest("id or ids required");
    }
}
