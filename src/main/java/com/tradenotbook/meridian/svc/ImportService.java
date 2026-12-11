package com.tradenotbook.meridian.svc;

import com.tradenotbook.meridian.api.ApiException;
import com.tradenotbook.meridian.domain.Account;
import com.tradenotbook.meridian.domain.Execution;
import com.tradenotbook.meridian.domain.ImportTemplate;
import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.domain.WorkspaceKV;
import com.tradenotbook.meridian.repo.AccountRepo;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.ImportTemplateRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.repo.WorkspaceKVRepo;
import com.tradenotbook.meridian.support.Json;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * CSV import pipeline (port of src/app/api/import/route.ts):
 * round-trip rows and raw fills matched into round trips with
 * FIFO/LIFO lot queues, sha256 dedupe, batch bookkeeping for undo and
 * optional import-template persistence.
 */
@Service
public class ImportService {

    private final AccountRepo accountRepo;
    private final TradeRepo tradeRepo;
    private final ExecutionRepo executionRepo;
    private final TradeTagRepo tradeTagRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final ImportTemplateRepo templateRepo;
    private final WorkspaceKVRepo kvRepo;

    public ImportService(AccountRepo accountRepo, TradeRepo tradeRepo, ExecutionRepo executionRepo,
                         TradeTagRepo tradeTagRepo, TradeAttachmentRepo attachmentRepo,
                         TradeRuleCheckRepo ruleCheckRepo, ImportTemplateRepo templateRepo,
                         WorkspaceKVRepo kvRepo) {
        this.accountRepo = accountRepo;
        this.tradeRepo = tradeRepo;
        this.executionRepo = executionRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.templateRepo = templateRepo;
        this.kvRepo = kvRepo;
    }

    /* ------------------------------ parsing ------------------------------- */

    private static Double parseNum(String v) {
        if (v == null) return null;
        String cleaned = v.replaceAll("[$,\\s]", "");
        if (cleaned.isEmpty() || "-".equals(cleaned)) return null;
        try {
            double n = Double.parseDouble(cleaned);
            return Double.isFinite(n) ? n : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final List<DateTimeFormatter> TIME_FORMATS = List.of(
            DateTimeFormatter.ISO_INSTANT,                      // 2026-12-01T15:04:05Z / with offset
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),  // datetime-local
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("MM/dd/yyyy H:mm"));

    private static Instant parseTime(String v) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim().replaceAll("\\s+", " ");
        for (DateTimeFormatter f : TIME_FORMATS) {
            try {
                if (f == DateTimeFormatter.ISO_INSTANT) {
                    return Instant.parse(s);
                }
                LocalDateTime ldt = LocalDateTime.parse(s, f);
                return ldt.toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException ignored) {
                /* next format */
            }
        }
        return null;
    }

    private static String normalizeSide(String v) {
        if (v == null) return null;
        String s = v.trim().toUpperCase(Locale.ROOT);
        if (List.of("LONG", "BUY", "B", "BOT", "BUY_TO_OPEN").contains(s)) return "LONG";
        if (List.of("SHORT", "SELL", "S", "SLD", "SELL_TO_CLOSE").contains(s)) return "SHORT";
        return null;
    }

    private static String normKey(String v) {
        return v == null ? "" : v.trim().toUpperCase(Locale.ROOT);
    }

    /** Trading session bucket from the NY-hour of entry (port of sessionOfHour). */
    private static String sessionOfHour(Instant time, ZoneId tz) {
        int h = time.atZone(tz).getHour();
        if (h < 4) return "Overnight";
        if (h < 9) return "Pre-Market";
        if (h < 10.5) return "Open Drive";
        if (h < 12) return "Morning";
        if (h < 14) return "Midday";
        if (h < 15.5) return "Afternoon";
        if (h < 17) return "Close";
        return "Overnight";
    }

    /** Trading style from holding period: Scalp < 30m, Day < 8h, Swing < 7d, Position beyond. */
    private static String styleOfHold(Instant entry, Instant exit, String instrumentClass) {
        if (exit == null) return "crypto".equals(instrumentClass) ? "Swing" : "Day Trade";
        double mins = (exit.toEpochMilli() - entry.toEpochMilli()) / 60_000.0;
        if (mins < 30) return "Scalping";
        if (mins < 8 * 60) return "Day Trade";
        if (mins < 7 * 24 * 60) return "Swing";
        return "Position";
    }

    /* -------------------------------- hash -------------------------------- */

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hashOf(String accountId, String symbol, String side, double price, double qty, Instant time) {
        return sha256(accountId + "|" + normKey(symbol) + "|" + normKey(side) + "|"
                + Json.jsNum(price) + "|" + Json.jsNum(qty) + "|" + time.toString());
    }

    /* ------------------------------- payload ------------------------------- */

    public record Result(int imported, int skipped, String batchId) {
    }

    @SuppressWarnings("unchecked")
    @Transactional
    public Result importRows(Map<String, Object> body) {
        String accountId = String.valueOf(body.getOrDefault("accountId", ""));
        String mode = String.valueOf(body.getOrDefault("mode", ""));
        String grouping = body.getOrDefault("grouping", "FIFO").equals("LIFO") ? "LIFO" : "FIFO";
        List<Map<String, String>> rows = (List<Map<String, String>>) (List<?>) body.getOrDefault("rows", List.of());
        Map<String, String> mapping = (Map<String, String>) (Map<?, ?>) body.getOrDefault("mapping", Map.of());
        String templateName = body.get("templateName") == null ? null : String.valueOf(body.get("templateName"));
        boolean saveTemplate = Boolean.TRUE.equals(body.get("saveTemplate"));

        if (accountId.isBlank() || !List.of("round-trip", "raw-fills").contains(mode)) {
            throw new ApiException(400, "Invalid import payload");
        }
        if (rows.isEmpty()) {
            Map<String, Object> err = Json.obj();
            err.put("error", "Invalid import payload");
            err.put("details", List.of(Map.of("path", "rows", "message", "at least one row required")));
            throw new ApiException(400, Json.write(err));
        }

        Account account = accountRepo.findById(accountId).orElse(null);
        if (account == null) throw new ApiException(404, "Account not found");

        ZoneId tz = ZoneId.of("America/New_York");
        WorkspaceKV settingsKv = kvRepo.findById("settings").orElse(null);
        if (settingsKv != null) {
            String z = String.valueOf(Json.readObject(settingsKv.value).getOrDefault("timezone", "America/New_York"));
            try {
                tz = ZoneId.of(z);
            } catch (Exception ignored) {
                /* default */
            }
        }

        List<String> createdIds = new ArrayList<>();
        int skipped = 0;

        Set<String> hashes = new HashSet<>();
        for (Execution e : executionRepo.findByDedupeHashIsNotNull()) hashes.add(e.dedupeHash);

        if ("round-trip".equals(mode)) {
            for (Map<String, String> row : rows) {
                String symbol = row.get(mapping.get("symbol"));
                String side = normalizeSide(row.get(mapping.get("side")));
                Double qty = parseNum(row.get(mapping.get("quantity")));
                Double entryPrice = parseNum(row.get(mapping.get("entryPrice")));
                Double exitPriceRaw = mapping.get("exitPrice") == null ? null : parseNum(row.get(mapping.get("exitPrice")));
                Instant entryTime = parseTime(row.get(mapping.get("entryTime")));
                Instant exitTime = mapping.get("exitTime") == null ? null : parseTime(row.get(mapping.get("exitTime")));
                double commission = mapping.get("commission") == null ? 0
                        : (parseNum(row.get(mapping.get("commission"))) == null ? 0 : Math.abs(parseNum(row.get(mapping.get("commission")))));
                Double stopLoss = mapping.get("stopLoss") == null ? null : parseNum(row.get(mapping.get("stopLoss")));
                Double takeProfit = mapping.get("takeProfit") == null ? null : parseNum(row.get(mapping.get("takeProfit")));

                if (symbol == null || symbol.isBlank() || side == null || qty == null || entryPrice == null || entryTime == null) {
                    skipped++;
                    continue;
                }
                String hash = hashOf(accountId, symbol, "LONG".equals(side) ? "BUY" : "SELL", entryPrice, qty, entryTime);
                if (hashes.contains(hash)) {
                    skipped++;
                    continue;
                }
                hashes.add(hash);
                Trade t = mkTrade(accountId, symbol, side, qty, entryPrice, exitPriceRaw, entryTime, exitTime,
                        commission, stopLoss, takeProfit, tz);
                tradeRepo.save(t);
                createdIds.add(t.id);
                executionRepo.save(new Execution(t.id, entryTime, "LONG".equals(side) ? "BUY" : "SELL",
                        entryPrice, qty, "ENTRY", "Imported fill", hash));
                if (exitPriceRaw != null && exitTime != null) {
                    executionRepo.save(new Execution(t.id, exitTime, "LONG".equals(side) ? "SELL" : "BUY",
                            exitPriceRaw, qty, "EXIT", "Imported fill"));
                }
            }
        } else {
            /* ---- raw fills → FIFO/LIFO matching into round trips ---- */
            record Fill(String symbol, String side, double price, double qty, Instant time, double commission) {
            }
            List<Fill> fills = new ArrayList<>();
            for (Map<String, String> row : rows) {
                String symbol = row.get(mapping.get("symbol"));
                String side = normalizeSide(row.get(mapping.get("side")));
                Double price = parseNum(row.get(mapping.get("entryPrice")));
                Double qty = parseNum(row.get(mapping.get("quantity")));
                Instant time = parseTime(row.get(mapping.get("entryTime")));
                double commission = mapping.get("commission") == null ? 0
                        : (parseNum(row.get(mapping.get("commission"))) == null ? 0 : Math.abs(parseNum(row.get(mapping.get("commission")))));
                if (symbol == null || symbol.isBlank() || side == null || price == null || qty == null || time == null) {
                    skipped++;
                    continue;
                }
                fills.add(new Fill(symbol.toUpperCase(Locale.ROOT), "LONG".equals(side) ? "BUY" : "SELL", price, qty, time, commission));
            }
            fills.sort((a, b) -> Long.compare(a.time().toEpochMilli(), b.time().toEpochMilli()));

            record Lot(String side, double price, double qty, Instant time, double commission) {
            }
            Map<String, List<Lot>> queues = new LinkedHashMap<>();

            for (Fill fill : fills) {
                List<Lot> queue = queues.computeIfAbsent(fill.symbol(), k -> new ArrayList<>());

                // close against opposite-side lots
                double remaining = fill.qty();
                while (remaining > 0) {
                    String openSide = "BUY".equals(fill.side()) ? "SELL" : "BUY";
                    Integer lotIdx = null;
                    for (int i = 0; i < queue.size(); i++) {
                        if (openSide.equals(queue.get(i).side()) && queue.get(i).qty() > 0) {
                            if (lotIdx == null || "FIFO".equals(grouping)) {
                                lotIdx = i;
                                if ("FIFO".equals(grouping)) break;
                            }
                        }
                    }
                    if (lotIdx == null) break;
                    Lot lot = queue.get(lotIdx);
                    double matched = Math.min(lot.qty(), remaining);

                    String entryHash = hashOf(accountId, fill.symbol(), lot.side(), lot.price(), matched, lot.time());
                    if (!hashes.contains(entryHash)) {
                        hashes.add(entryHash);
                        Instant exitTime = fill.time();
                        String tradeSide = "BUY".equals(lot.side()) ? "LONG" : "SHORT";
                        double commission = Math.round((lot.commission() + fill.commission()) * 100) / 100.0;
                        Trade t = mkTrade(accountId, fill.symbol(), tradeSide, matched, lot.price(), fill.price(),
                                lot.time(), exitTime, commission, null, null, tz);
                        tradeRepo.save(t);
                        createdIds.add(t.id);
                        executionRepo.save(new Execution(t.id, lot.time(), lot.side(), lot.price(), matched,
                                "ENTRY", "Imported fill (" + grouping + ")", entryHash));
                        executionRepo.save(new Execution(t.id, exitTime, fill.side(), fill.price(), matched,
                                "EXIT", "Imported fill (" + grouping + ")"));
                    } else {
                        skipped++;
                    }

                    lot = new Lot(lot.side(), lot.price(), lot.qty() - matched, lot.time(), lot.commission());
                    remaining -= matched;
                    if (lot.qty() <= 0) queue.remove(lotIdx.intValue());
                    else queue.set(lotIdx, lot);
                }

                if (remaining > 0) {
                    queue.add(new Lot(fill.side(), fill.price(), remaining, fill.time(), fill.commission()));
                }
            }

            // remaining open lots → open positions (salt the hash so a partial-close
            // remainder is never confused with the matched portion of the same fill)
            for (Map.Entry<String, List<Lot>> e : queues.entrySet()) {
                String symbol = e.getKey();
                for (Lot lot : e.getValue()) {
                    if (lot.qty() <= 0) continue;
                    String entryHash = hashOf(accountId, symbol, lot.side(), lot.price(), lot.qty(), lot.time()) + "-open";
                    if (hashes.contains(entryHash)) {
                        skipped++;
                        continue;
                    }
                    hashes.add(entryHash);
                    Trade t = mkTrade(accountId, symbol, "BUY".equals(lot.side()) ? "LONG" : "SHORT",
                            lot.qty(), lot.price(), null, lot.time(), null, lot.commission(), null, null, tz);
                    tradeRepo.save(t);
                    createdIds.add(t.id);
                    executionRepo.save(new Execution(t.id, lot.time(), lot.side(), lot.price(), lot.qty(),
                            "ENTRY", "Imported open fill", entryHash));
                }
            }
        }

        /* ---- batch bookkeeping for undo ---- */
        String batchId = UUID.randomUUID().toString();
        Map<String, Object> batchValue = Json.obj();
        batchValue.put("tradeIds", createdIds);
        batchValue.put("at", Instant.now().toString());
        batchValue.put("mode", mode);
        batchValue.put("grouping", grouping);
        WorkspaceKV kv = new WorkspaceKV();
        kv.key = "import-batch:" + batchId;
        kv.value = Json.write(batchValue);
        kvRepo.save(kv);

        /* ---- optional template save ---- */
        if (saveTemplate && templateName != null && !templateName.isBlank()) {
            ImportTemplate existing = templateRepo.findFirstByName(templateName).orElse(null);
            String mappingJson = Json.write(mapping);
            if (existing != null) {
                existing.mapping = mappingJson;
                templateRepo.save(existing);
            } else {
                ImportTemplate t = new ImportTemplate();
                t.name = templateName;
                t.broker = account.broker;
                t.mapping = mappingJson;
                templateRepo.save(t);
            }
        }

        return new Result(createdIds.size(), skipped, batchId);
    }

    private Trade mkTrade(String accountId, String symbol, String side, double qty, Double entryPrice, Double exitPrice,
                         Instant entryTime, Instant exitTime, double commission, Double stopLoss, Double takeProfit,
                         ZoneId tz) {
        Instruments.Preset preset = Instruments.lookup(symbol);
        String status = exitPrice != null ? "CLOSED" : "OPEN";
        double plannedRisk = stopLoss != null ? Math.abs(entryPrice - stopLoss) * qty * (preset == null ? 1 : preset.multiplier()) : 0;

        Trade t = new Trade();
        t.accountId = accountId;
        t.symbol = symbol.toUpperCase(Locale.ROOT);
        t.instrumentClass = preset == null ? "equity" : preset.cls();
        t.side = side;
        t.quantity = qty;
        t.multiplier = preset == null ? 1 : preset.multiplier();
        t.tickSize = preset == null ? 0.01 : preset.tickSize();
        t.pipSize = preset == null ? 0 : preset.pipSize();
        t.entryPrice = entryPrice;
        t.exitPrice = exitPrice;
        t.stopLoss = stopLoss;
        t.takeProfit = takeProfit;
        t.entryTime = entryTime;
        t.exitTime = exitTime;
        t.commission = commission;
        t.fees = 0;
        t.swap = 0;
        t.status = status;
        t.playbookId = null;
        t.session = sessionOfHour(entryTime, tz);
        t.style = styleOfHold(entryTime, exitTime, preset == null ? "equity" : preset.cls());
        t.rating = 3;
        t.setup = "Imported";
        t.mistakes = "[]";
        t.marketCondition = "";
        t.timeframe = "";
        t.emotionPre = "";
        t.emotionDuring = "";
        t.emotionPost = "";
        t.lessons = "";
        t.mistakesNext = "";
        t.notes = "";
        t.expiredOption = false;
        t.mae = 0;
        t.mfe = 0;
        t.plannedRisk = plannedRisk;
        return t;
    }

    /* ------------------------------ undo batch ----------------------------- */

    @Transactional
    public Map<String, Object> deleteBatch(String batchId) {
        if (batchId == null || batchId.isBlank()) throw new ApiException(400, "batchId required");
        WorkspaceKV kv = kvRepo.findById("import-batch:" + batchId).orElse(null);
        if (kv == null) throw new ApiException(404, "Batch not found");
        List<String> tradeIds = Json.M.convertValue(
                Json.readTree(kv.value).path("tradeIds"),
                new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                });
        long deleted = 0;
        for (String id : tradeIds) {
            if (tradeRepo.existsById(id)) {
                // cascade children (Prisma onDelete: Cascade equivalent)
                executionRepo.deleteByTradeId(id);
                tradeTagRepo.deleteByTradeId(id);
                attachmentRepo.deleteByTradeId(id);
                ruleCheckRepo.deleteByTradeId(id);
                tradeRepo.deleteById(id);
                deleted++;
            }
        }
        kvRepo.delete(kv);
        Map<String, Object> out = Json.obj();
        out.put("ok", true);
        out.put("deleted", deleted);
        return out;
    }
}
