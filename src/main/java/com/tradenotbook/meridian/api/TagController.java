package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.domain.Tag;
import com.tradenotbook.meridian.repo.TagRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.svc.Serializers;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Port of src/app/api/tags/route.ts. */
@RestController
@RequestMapping("/api/tags")
public class TagController {

    private static final Pattern COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");

    private final TagRepo tagRepo;
    private final TradeTagRepo tradeTagRepo;
    private final Serializers serializers;

    public TagController(TagRepo tagRepo, TradeTagRepo tradeTagRepo, Serializers serializers) {
        this.tagRepo = tagRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.serializers = serializers;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return tagRepo.findAllByOrderByNameAsc().stream().map(serializers::tag).toList();
    }

    @PostMapping
    @Transactional
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        String name = String.valueOf(body.getOrDefault("name", ""));
        String color = String.valueOf(body.getOrDefault("color", ""));
        if (name.isBlank() || name.length() > 40 || !COLOR.matcher(color).matches()) {
            throw ApiException.badRequest("Invalid tag payload");
        }
        Tag existing = tagRepo.findByName(name).orElse(null);
        if (existing != null) return serializers.tag(existing);
        Tag tag = new Tag();
        tag.name = name;
        tag.color = color;
        tagRepo.save(tag);
        return serializers.tag(tag);
    }

    @DeleteMapping
    @Transactional
    public Map<String, Object> delete(@RequestParam(required = false) String id) {
        if (id == null || id.isBlank()) throw ApiException.badRequest("id required");
        Tag tag = tagRepo.findById(id).orElse(null);
        if (tag == null) throw ApiException.notFound("Tag not found");
        // join rows cascade (Prisma onDelete: Cascade equivalent)
        for (var link : tradeTagRepo.findAll()) {
            if (id.equals(link.tagId)) tradeTagRepo.delete(link);
        }
        tagRepo.deleteById(id);
        return Map.of("ok", true);
    }
}
