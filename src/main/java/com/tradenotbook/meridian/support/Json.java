package com.tradenotbook.meridian.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Shared Jackson mapper plus the small JSON helpers the API layer uses to
 * mirror the TypeScript serializers (safe array parse, read-write tree,
 * JS-style number formatting for dedupe hashes).
 */
public final class Json {

    public static final ObjectMapper M = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .findAndRegisterModules();

    private Json() {
    }

    /** Ordered JSON object builder — LinkedHashMap keeps insertion order. */
    public static Map<String, Object> obj() {
        return new java.util.LinkedHashMap<>();
    }

    /** ordered key/value builder: obj("k1", v1, "k2", v2, …) */
    public static Map<String, Object> obj(Object... kv) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    public static String write(Object value) {
        try {
            return M.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json write failed", e);
        }
    }

    /** lenient parse: null on malformed input (mirrors safeJsonArray / try-catch blocks). */
    public static JsonNode readTree(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return M.readTree(raw);
        } catch (Exception e) {
            return null;
        }
    }

    /** Equivalent of safeJsonArray(): parse a JSON string into String[]. */
    public static List<String> stringArray(String raw) {
        JsonNode node = readTree(raw);
        if (node == null || !node.isArray()) return new ArrayList<>();
        List<String> out = new ArrayList<>();
        for (JsonNode n : node) out.add(n.asText());
        return out;
    }

    public static Map<String, Object> readObject(String raw) {
        JsonNode node = readTree(raw);
        if (node == null || !node.isObject()) return obj();
        return M.convertValue(node, new TypeReference<Map<String, Object>>() {});
    }

    /**
     * Render a double the way JavaScript template literals do
     * (1.0 -> "1", 664.5 -> "664.5"). Used for import dedupe hashes so
     * hashes stay interchangeable with the Node implementation.
     */
    public static String jsNum(double v) {
        if (v == Math.rint(v) && !Double.isInfinite(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        String s = Double.toString(v);
        if (s.endsWith(".0")) return s.substring(0, s.length() - 2);
        return s;
    }
}
