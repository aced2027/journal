package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.NotebookFolder;
import com.tradenotbook.meridian.repo.NotebookFolderRepo;
import com.tradenotbook.meridian.svc.Serializers;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/folders/route.ts. */
@RestController
@RequestMapping("/api/folders")
public class FolderController {

    private final NotebookFolderRepo folderRepo;
    private final com.tradenotbook.meridian.repo.NotebookNoteRepo noteRepo;

    public FolderController(NotebookFolderRepo folderRepo,
                            com.tradenotbook.meridian.repo.NotebookNoteRepo noteRepo) {
        this.folderRepo = folderRepo;
        this.noteRepo = noteRepo;
    }

    @PostMapping
    @Transactional
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        String name = String.valueOf(body.getOrDefault("name", ""));
        if (name.isBlank() || name.length() > 60) throw ApiException.badRequest("Invalid folder name");
        if (folderRepo.findFirstByName(name).isPresent()) {
            throw ApiException.conflict("Folder already exists");
        }
        NotebookFolder folder = new NotebookFolder();
        folder.name = name;
        folder.sortOrder = (int) folderRepo.count();
        folderRepo.save(folder);
        return Serializers.folder(folder);
    }

    @DeleteMapping
    @Transactional
    public Map<String, Object> delete(@RequestParam(required = false) String id) {
        if (id == null || id.isBlank()) throw ApiException.badRequest("id required");
        NotebookFolder folder = folderRepo.findById(id).orElse(null);
        if (folder == null) throw ApiException.notFound("Folder not found");
        if (folder.isSystem) throw ApiException.badRequest("System folders cannot be deleted");
        // notes keep running, without a folder (onDelete: SetNull equivalent)
        for (var n : noteRepo.findAll()) {
            if (id.equals(n.folderId)) {
                n.folderId = null;
                noteRepo.save(n);
            }
        }
        folderRepo.deleteById(id);
        return Map.of("ok", true);
    }
}
