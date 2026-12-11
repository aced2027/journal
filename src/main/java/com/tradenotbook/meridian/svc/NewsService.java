package com.tradenotbook.meridian.svc;

import com.tradenotbook.meridian.support.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live financial news feed (port of src/app/api/news/route.ts).
 *
 * Primary source: newsdata.io /api/2/market polled with a market query,
 * sorted freshest-first. Robustness / credit management (free tier):
 * responses are cached server-side and served stale when the upstream is
 * exhausted / rate-limited; if newsdata.io fails outright we degrade
 * gracefully to a Google News RSS poll (headlines tone-classified by
 * keyword). Only the most important headlines survive: relevance gate,
 * dedupe, recency cap, scoring (recency + source prominence + market
 * relevance + image), capped at MAX_ITEMS.
 */
@Service
public class NewsService {

    @Value("${news.newdata-api-key:}")
    private String newsdataKey;

    private static final String NEWSDATA_QUERY = "stock market OR market movement OR wall street";
    private static final String RSS_URL =
            "https://news.google.com/rss/search?q=stock+market+OR+market+movement+when:2d&hl=en-US&gl=US&ceid=US:en";

    private static final long CACHE_TTL_MS = 5 * 60 * 1000;
    private static final int MAX_ITEMS = 12;
    private static final double MAX_AGE_HOURS = 7 * 24;
    private static final Duration FETCH_TIMEOUT = Duration.ofMillis(9000);

    /* image proxy cache (feed-allow-listed URLs only) */
    private static final long IMAGE_TTL_MS = 30 * 60 * 1000;
    private static final long IMAGE_MAX_BYTES = 3 * 1024 * 1024;
    private static final int IMAGE_CACHE_MAX = 48;

    private record CachedImage(byte[] buf, String contentType, long at) {
    }

    private record CacheEntry(long at, Map<String, Object> payload) {
    }

    private volatile CacheEntry cache;
    private final Map<String, CachedImage> imageCache = new ConcurrentHashMap<>();

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /* ------------------------------ utilities ------------------------------- */

    private static String decodeXmlEntities(String input) {
        String s = input.replaceAll("<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>", "$1")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'");
        Matcher dec = Pattern.compile("&#(\\d+);").matcher(s);
        s = dec.replaceAll(m -> new String(Character.toChars(Integer.parseInt(m.group(1)))));
        Matcher hex = Pattern.compile("&#x([0-9a-fA-F]+);").matcher(s);
        s = hex.replaceAll(m -> new String(Character.toChars(Integer.parseInt(m.group(1), 16))));
        return s.replace("&amp;", "&");
    }

    private static String stripHtml(String input) {
        return decodeXmlEntities(input)
                .replaceAll("<[^>]*>", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String normalizeTitle(String title) {
        String t = title.toLowerCase().replaceAll("[^a-z0-9]+", " ").trim();
        return t.length() > 90 ? t.substring(0, 90) : t;
    }

    private static double ageHours(String iso, long now) {
        try {
            long t = Instant.parse(iso).toEpochMilli();
            return Math.max(0, (now - t) / 3.6e6);
        } catch (Exception e) {
            return Double.POSITIVE_INFINITY;
        }
    }

    /** Accept only absolute http(s) image URLs. */
    private static String safeImageUrl(Object raw) {
        if (!(raw instanceof String u)) return null;
        String v = u.trim();
        if (!v.matches("(?i)^https?://.+")) return null;
        if (v.matches("(?i)only\\s+available|paid\\s+plan")) return null;
        return v;
    }

    /** Headline must mention markets (or carry an exchange ticker) to qualify. */
    private static final Pattern MARKET_LEXICON = Pattern.compile(
            "\\b(stock|stocks|market|markets|shares?|equit(?:y|ies)|nasdaq|nyse|dow|s&p|spx|nifty|sensex|nikkei|hang\\s?seng|dax|ftse|wall\\s?street|index|indices|rally|rallies|selloff|sell-off|bull(?:ish)?|bear(?:ish)?|fed|fomc|earnings|revenue|profit|loss|ipo|valuation|dividend|ticker|intraday|closing|open(?:s|ed)? (?:higher|lower|flat)|price target|upgrade|downgrade)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern BULLISH_RE = Pattern.compile(
            "\\b(surges?|surged|soars?|soared|rally|rallies|rallying|jumps?|jumped|gains?|gained|rises?|rising|rose|climbs?|climbed|record high|all-time high|beats?|beat estimates|outperforms?|upgrades?|upgraded|bullish|rebounds?|rebound|recovers?|boom|profits?|tops? estimates|blowout|upbeat|strong(?:er|est)? (?:earnings|results|growth|demand)| optimism|optimistic)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern BEARISH_RE = Pattern.compile(
            "\\b(plunges?|plunged|plummets?|plummeted|sinks?|sinking|sank|falls?|falling|fell|drops?|dropped|dropping|slumps?|slumped|crashes?|crashed|crashing|tumbles?|tumbled|loss(?:es)?|miss(?:es)?|missed|downgrades?|downgraded|bearish|selloff|sell-off|recession|fears?|warns?|warning|weak(?:er|est)? (?:earnings|results|guidance|demand|sales)|cuts? (?:guidance|outlook|forecast|jobs)|slides?|slid|turmoil|selloffs?|concerns? over)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PAID_PLACEHOLDER = Pattern.compile("only available in paid plans", Pattern.CASE_INSENSITIVE);

    private static final Pattern MAJOR_OUTLET = Pattern.compile(
            "reuters|bloomberg|cnbc|wsj|marketwatch|financial times|barron's|investing\\.com|yahoo finance|forbes|associated press",
            Pattern.CASE_INSENSITIVE);

    private static String inferSentiment(String title) {
        if (BULLISH_RE.matcher(title).find()) return "positive";
        if (BEARISH_RE.matcher(title).find()) return "negative";
        return "neutral";
    }

    /* --------------------------- importance core ---------------------------- */

    private record ScoredItem(Map<String, Object> item, double score) {
    }

    private List<Map<String, Object>> dedupeAndScore(List<ScoredItem> items, long now) {
        Set<String> seen = new HashSet<>();
        List<ScoredItem> kept = new ArrayList<>();
        for (ScoredItem si : items) {
            Map<String, Object> item = si.item();
            String title = String.valueOf(item.get("title"));
            String url = String.valueOf(item.get("url"));
            List<?> tickers = (List<?>) item.getOrDefault("tickers", List.of());
            if (title.length() < 15 || url.isEmpty()) continue;
            try {
                Instant.parse(String.valueOf(item.get("publishedAt")));
            } catch (Exception e) {
                continue;
            }
            if (!MARKET_LEXICON.matcher(title).find() && tickers.isEmpty()) continue;
            if (ageHours(String.valueOf(item.get("publishedAt")), now) > MAX_AGE_HOURS) continue;
            String key = normalizeTitle(title);
            if (key.isEmpty() || seen.contains(key)) continue;
            seen.add(key);
            kept.add(si);
        }
        kept.sort((a, b) -> Double.compare(b.score(), a.score()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (ScoredItem si : kept) {
            if (out.size() >= MAX_ITEMS) break;
            out.add(si.item());
        }
        return out;
    }

    /* ------------------------------ newsdata.io ------------------------------ */

    private List<ScoredItem> mapNewsdata(List<Map<String, Object>> raw, long now) {
        List<ScoredItem> out = new ArrayList<>();
        int order = 0;
        for (Map<String, Object> r : raw) {
            String publishedAt = str(r.getOrDefault("published_at", r.getOrDefault("fetched_at", "")));
            Object sentimentRaw = nested(r, "ai", "sentiment", "label");
            String sentiment = List.of("positive", "negative", "neutral").contains(String.valueOf(sentimentRaw))
                    ? String.valueOf(sentimentRaw) : null;

            String aiSummary = str(nested(r, "ai", "summary"));
            String summarySource = (PAID_PLACEHOLDER.matcher(aiSummary).find() || aiSummary.length() < 40)
                    ? str(r.getOrDefault("meta_description", r.getOrDefault("description", "")))
                    : aiSummary;
            String summary = stripHtml(summarySource);

            double priority = r.get("source") instanceof Map<?, ?> src && src.get("priority") instanceof Number p
                    ? p.doubleValue() : 0;

            Set<String> tickerSet = new java.util.LinkedHashSet<>();
            if (r.get("ticker") instanceof List<?> tl) {
                for (Object t : tl) {
                    String s = String.valueOf(t);
                    if (!s.isEmpty() && s.length() <= 10 && !PAID_PLACEHOLDER.matcher(s).find()) tickerSet.add(s);
                    if (tickerSet.size() >= 4) break;
                }
            }
            List<String> tickers = new ArrayList<>(tickerSet);
            String image = safeImageUrl(nested(r, "media", "image_url"));

            double age = ageHours(publishedAt, now);
            double score = 0;
            if (Double.isFinite(age)) score += Math.max(0, 60 - age * 1.5);
            score += Math.min(25, priority / 40000.0);
            if (!tickers.isEmpty()) score += 8;
            if (sentiment != null) score += 4;
            if (image != null) score += 4;
            if (summary.length() > 80) score += 3;
            score += Math.max(0, 20 - order * 2);

            Map<String, Object> item = Json.obj();
            item.put("id", str(r.getOrDefault("id", r.getOrDefault("url", order + "-" + publishedAt))));
            item.put("title", stripHtml(str(r.getOrDefault("title", ""))));
            item.put("summary", summary);
            item.put("url", str(r.getOrDefault("url", "")));
            item.put("image", image);
            item.put("sourceName", str(nested(r, "source", "name") == null ? "Newsdata" : nested(r, "source", "name")));
            item.put("sourceIcon", safeImageUrl(nested(r, "source", "icon_url")));
            try {
                item.put("publishedAt", Instant.parse(publishedAt).toString());
            } catch (Exception e) {
                item.put("publishedAt", Instant.ofEpochMilli(now).toString());
            }
            item.put("tickers", tickers);
            item.put("sentiment", sentiment);
            Object tags = nested(r, "ai", "tag");
            List<String> tagList = new ArrayList<>();
            if (tags instanceof List<?> tl) {
                for (int i = 0; i < tl.size() && i < 3; i++) tagList.add(String.valueOf(tl.get(i)));
            }
            item.put("tags", tagList);
            out.add(new ScoredItem(item, score));
            order++;
        }
        return out;
    }

    private List<ScoredItem> fetchNewsdata(long now) throws Exception {
        String url = "https://newsdata.io/api/2/market?apikey=" + newsdataKey
                + "&q=" + java.net.URLEncoder.encode(NEWSDATA_QUERY, java.nio.charset.StandardCharsets.UTF_8)
                + "&sort=pubdatedesc&language=en";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(FETCH_TIMEOUT)
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        Map<String, Object> data = Json.M.readValue(res.body(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
        });
        if (res.statusCode() < 200 || res.statusCode() >= 300 || !"success".equals(data.get("status"))
                || !(data.get("results") instanceof List)) {
            throw new IllegalStateException("newsdata.io: HTTP " + res.statusCode());
        }
        List<Map<String, Object>> results = (List<Map<String, Object>>) (List<?>) data.get("results");
        return mapNewsdata(results, now);
    }

    /* --------------------------- Google News RSS ---------------------------- */

    private List<ScoredItem> parseRss(String xml, long now) {
        List<ScoredItem> out = new ArrayList<>();
        Matcher blocks = Pattern.compile("<item>[\\s\\S]*?</item>").matcher(xml);
        int order = 0;
        while (blocks.find()) {
            String block = blocks.group();
            String title = stripHtml(pick(block, "title"));
            String sourceName = "";
            Matcher sm = Pattern.compile("<source(?:\\s[^>]*)?>([\\s\\S]*?)</source>").matcher(block);
            if (sm.find()) sourceName = stripHtml(sm.group(1));
            if (sourceName.isEmpty()) sourceName = "Google News";
            if (title.toLowerCase().endsWith(" - " + sourceName.toLowerCase())) {
                title = title.substring(0, title.length() - sourceName.length() - 3).trim();
            }
            String descRaw = pick(block, "description");
            String summary = stripHtml(descRaw);
            summary = summary.length() > 220 ? summary.substring(0, 220) : summary;
            String img = null;
            Matcher im = Pattern.compile("<img[^>]+src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE).matcher(descRaw);
            if (im.find()) img = safeImageUrl(im.group(1));
            String pubDateRaw = pick(block, "pubDate");
            Long publishedMs = null;
            try {
                publishedMs = java.time.ZonedDateTime.parse(pubDateRaw,
                        java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
            } catch (Exception ignored) {
                /* no parseable date */
            }
            double age = publishedMs == null ? Double.POSITIVE_INFINITY : (now - publishedMs) / 3.6e6;

            double score = 0;
            if (Double.isFinite(age)) score += Math.max(0, 60 - age * 2);
            score += Math.max(0, 30 - order * 2.5);
            if (MAJOR_OUTLET.matcher(sourceName).find()) score += 10;

            String sentiment = inferSentiment(title);
            if (!"neutral".equals(sentiment)) score += 4;
            if (img != null) score += 4;

            Map<String, Object> item = Json.obj();
            item.put("id", !pick(block, "guid").isEmpty() ? pick(block, "guid") : order + "-" + title);
            item.put("title", title);
            item.put("summary", summary);
            item.put("url", pick(block, "link"));
            item.put("image", img);
            item.put("sourceName", sourceName);
            item.put("sourceIcon", null);
            item.put("publishedAt", publishedMs == null ? "" : Instant.ofEpochMilli(publishedMs).toString());
            item.put("tickers", new ArrayList<String>());
            item.put("sentiment", sentiment);
            item.put("tags", new ArrayList<String>());
            out.add(new ScoredItem(item, score));
            order++;
        }
        return out;
    }

    private static String pick(String block, String tag) {
        Matcher m = Pattern.compile("<" + tag + "(?:\\s[^>]*)?>([\\s\\S]*?)</" + tag + ">").matcher(block);
        return m.find() ? m.group(1) : "";
    }

    private List<ScoredItem> fetchGoogleNews(long now) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(RSS_URL))
                .timeout(FETCH_TIMEOUT)
                .header("Accept", "application/rss+xml, application/xml, text/xml, */*")
                .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko)")
                .GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new IllegalStateException("Google News RSS: HTTP " + res.statusCode());
        }
        return parseRss(res.body(), now);
    }

    /* ------------------------------- handler -------------------------------- */

    public Map<String, Object> feed(boolean fresh) {
        long now = System.currentTimeMillis();
        if (!fresh && cache != null && now - cache.at() < CACHE_TTL_MS) {
            return cache.payload();
        }
        List<ScoredItem> items;
        String source;
        String warning = null;
        try {
            if (newsdataKey == null || newsdataKey.isBlank()) {
                throw new IllegalStateException("NEWSDATA_API_KEY not configured — using RSS fallback");
            }
            items = fetchNewsdata(now);
            source = "newsdata.io";
            if (items.isEmpty()) throw new IllegalStateException("newsdata.io returned no usable results");
        } catch (Exception primaryError) {
            warning = primaryError.getMessage();
            try {
                items = fetchGoogleNews(now);
                source = "Google News";
            } catch (Exception fallbackError) {
                if (cache != null) {
                    Map<String, Object> stale = new LinkedHashMap<>(cache.payload());
                    stale.put("warning", "Live sources unreachable — showing the cached feed. ("
                            + warning + " | " + fallbackError.getMessage() + ")");
                    return stale;
                }
                Map<String, Object> err = Json.obj();
                err.put("ok", false);
                err.put("error", "All news sources failed. newsdata.io: " + warning
                        + " | Google News: " + fallbackError.getMessage());
                err.put("__status__", 502);
                return err;
            }
        }
        Map<String, Object> payload = Json.obj();
        payload.put("ok", true);
        payload.put("source", source);
        payload.put("fetchedAt", Instant.ofEpochMilli(now).toString());
        payload.put("items", dedupeAndScore(items, now));
        if (warning != null) payload.put("warning", warning);

        if (!((List<?>) payload.get("items")).isEmpty()) {
            cache = new CacheEntry(now, payload);
        }
        return payload;
    }

    /* ------------------------------ image proxy ------------------------------ */

    public boolean isKnownImageUrl(String u) {
        if (imageCache.containsKey(u)) return true;
        return cache != null && ((List<Map<String, Object>>) cache.payload().get("items"))
                .stream().anyMatch(i -> u.equals(i.get("image")));
    }

    public record FetchedImage(byte[] buf, String contentType) {
    }

    public FetchedImage fetchImage(String url) throws Exception {
        CachedImage hit = imageCache.get(url);
        if (hit != null && System.currentTimeMillis() - hit.at() < IMAGE_TTL_MS) {
            return new FetchedImage(hit.buf(), hit.contentType());
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                .GET().build();
        HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() < 200 || res.statusCode() >= 300) throw new IllegalStateException("HTTP " + res.statusCode());
        String contentType = res.headers().firstValue("content-type").orElse("");
        if (!contentType.startsWith("image/")) throw new IllegalStateException("not an image");
        byte[] buf = res.body();
        if (buf.length > IMAGE_MAX_BYTES) throw new IllegalStateException("too large");

        if (imageCache.size() >= IMAGE_CACHE_MAX) {
            imageCache.keySet().stream()
                    .min((a, b) -> Long.compare(imageCache.get(a).at(), imageCache.get(b).at()))
                    .ifPresent(imageCache::remove);
        }
        imageCache.put(url, new CachedImage(buf, contentType, System.currentTimeMillis()));
        return new FetchedImage(buf, contentType);
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    @SuppressWarnings("unchecked")
    private static Object nested(Map<String, Object> map, String... path) {
        Object cur = map;
        for (String key : path) {
            if (!(cur instanceof Map<?, ?>)) return null;
            cur = ((Map<String, Object>) cur).get(key);
        }
        return cur;
    }
}
