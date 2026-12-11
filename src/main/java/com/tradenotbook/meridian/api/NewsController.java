package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.svc.NewsService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/news/route.ts. */
@RestController
@RequestMapping("/api/news")
public class NewsController {

    private final NewsService newsService;

    public NewsController(NewsService newsService) {
        this.newsService = newsService;
    }

    @GetMapping
    public ResponseEntity<byte[]> news(@RequestParam(name = "img", required = false) String img,
                                        @RequestParam(name = "fresh", required = false) String fresh) {
        // image proxy: /api/news?img=<encoded url> (feed allow-listed URLs only)
        if (img != null && !img.isBlank()) {
            if (!img.matches("(?i)^https?://.+") || !newsService.isKnownImageUrl(img)) {
                return ResponseEntity.notFound().build();
            }
            try {
                NewsService.FetchedImage image = newsService.fetchImage(img);
                return ResponseEntity.ok()
                        .header("Content-Type", image.contentType())
                        .header("Cache-Control", "public, max-age=1800, immutable")
                        .body(image.buf());
            } catch (Exception e) {
                return ResponseEntity.notFound().build();
            }
        }

        Map<String, Object> payload = newsService.feed("1".equals(fresh));
        int status = payload.get("__status__") instanceof Integer s ? s : 200;
        payload.remove("__status__");
        return ResponseEntity.status(status)
                .header("Cache-Control", "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(com.tradenotbook.meridian.support.Json.write(payload).getBytes());
    }
}
