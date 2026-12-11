package com.tradenotbook.meridian.svc;

import com.tradenotbook.meridian.domain.Account;
import com.tradenotbook.meridian.domain.Execution;
import com.tradenotbook.meridian.domain.ImportTemplate;
import com.tradenotbook.meridian.domain.NotebookFolder;
import com.tradenotbook.meridian.domain.NotebookNote;
import com.tradenotbook.meridian.domain.Playbook;
import com.tradenotbook.meridian.domain.PlaybookRule;
import com.tradenotbook.meridian.domain.Tag;
import com.tradenotbook.meridian.domain.Trade;
import com.tradenotbook.meridian.domain.TradeAttachment;
import com.tradenotbook.meridian.domain.TradeRuleCheck;
import com.tradenotbook.meridian.domain.TradeTag;
import com.tradenotbook.meridian.domain.WorkspaceKV;
import com.tradenotbook.meridian.repo.AccountRepo;
import com.tradenotbook.meridian.repo.ExecutionRepo;
import com.tradenotbook.meridian.repo.ImportTemplateRepo;
import com.tradenotbook.meridian.repo.NotebookFolderRepo;
import com.tradenotbook.meridian.repo.NotebookNoteRepo;
import com.tradenotbook.meridian.repo.PlaybookRepo;
import com.tradenotbook.meridian.repo.PlaybookRuleRepo;
import com.tradenotbook.meridian.repo.TagRepo;
import com.tradenotbook.meridian.repo.TradeAttachmentRepo;
import com.tradenotbook.meridian.repo.TradeRepo;
import com.tradenotbook.meridian.repo.TradeRuleCheckRepo;
import com.tradenotbook.meridian.repo.TradeTagRepo;
import com.tradenotbook.meridian.repo.WorkspaceKVRepo;
import com.tradenotbook.meridian.support.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Workspace seeder — Java port of prisma/seed.ts.
 *
 * Realistic institutional sample book: 4 accounts, 6 playbooks, ~80 trades
 * across futures / FX / equities / options / crypto over the last 45
 * days, notebook, tags, templates, and workspace settings.
 * Deterministic via seeded RNG (mulberry32). Runs automatically when the
 * database is empty (app.seed-on-empty=true); never wipes an existing
 * workspace.
 */
@Component
public class WorkspaceSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceSeeder.class);
    private static final ZoneId TZ = ZoneId.of("America/New_York");

    /* ------------------------------- seeded rng ------------------------------ */

    /** mulberry32 — same algorithm as the TypeScript seed. */
    static final class Rng {
        private int a;

        Rng(int seed) {
            this.a = seed;
        }

        double next() {
            a |= 0;
            a = (a + 0x6d2b79f5) | 0;
            int t = imul(a ^ (a >>> 15), 1 | a);
            t = (t + imul(t ^ (t >>> 7), 61 | t)) ^ t;
            // JS `>>> 0` yields uint32; emulate by masking the sign bit into a long
            return ((long) (t ^ (t >>> 14)) & 0xFFFFFFFFL) / 4294967296.0;
        }

        private static int imul(int x, int y) {
            return (int) (((long) x * y) & 0xFFFFFFFFL);
        }

        int ri(int min, int max) {
            return (int) Math.floor(next() * (max - min + 1)) + min;
        }

        double rf(double min, double max) {
            return next() * (max - min) + min;
        }

        <T> T pick(T[] arr) {
            return arr[(int) Math.floor(next() * arr.length)];
        }

        boolean chance(double p) {
            return next() < p;
        }

        static double round(double v, int d) {
            double f = Math.pow(10, d);
            return Math.round(v * f) / f;
        }
    }

    /* -------------------------------- catalog -------------------------------- */

    record SymDef(String sym, String cls, double mult, double tick, double pip, double base, double drift,
                  double stop0, double stop1, double[] qty, String acct, String tf, double commPerUnit,
                  boolean weekend) {

        SymDef(String sym, String cls, double mult, double tick, double pip, double base, double drift,
               double stop0, double stop1, double[] qty, String acct, String tf, double commPerUnit) {
            this(sym, cls, mult, tick, pip, base, drift, stop0, stop1, qty, acct, tf, commPerUnit, false);
        }
    }

    private static final SymDef[] SYMS = {
            new SymDef("ES", "future", 50, 0.25, 0, 6650, 330, 9, 16, new double[]{1, 2, 3}, "fut", "5m", 2.6),
            new SymDef("NQ", "future", 20, 0.25, 0, 24350, 2050, 28, 55, new double[]{1, 2}, "fut", "15m", 2.6),
            new SymDef("CL", "future", 1000, 0.01, 0, 58.4, 4.6, 0.38, 0.7, new double[]{1, 2}, "fut", "5m", 3.2),
            new SymDef("GC", "future", 100, 0.1, 0, 3980, 240, 12, 22, new double[]{1, 2}, "fut", "15m", 3.4),
            new SymDef("EURUSD", "forex", 100000, 0.00001, 0.0001, 1.0432, 0.041, 0.0012, 0.0022, new double[]{0.5, 1, 1.5}, "fx", "15m", 3.5),
            new SymDef("GBPUSD", "forex", 100000, 0.00001, 0.0001, 1.2518, 0.038, 0.0014, 0.0024, new double[]{0.5, 1}, "fx", "15m", 3.5),
            new SymDef("SPY", "equity", 1, 0.01, 0, 664, 33, 1.6, 2.8, new double[]{100, 150, 200}, "eq", "5m", 0.01),
            new SymDef("AAPL", "equity", 1, 0.01, 0, 254, 22, 1.1, 2.2, new double[]{80, 120, 160}, "eq", "5m", 0.008),
            new SymDef("SPY 690C", "option", 100, 0.01, 0, 2.1, 2.4, 0.45, 0.8, new double[]{2, 3, 5}, "opt", "5m", 0.65),
            new SymDef("AAPL 280C", "option", 100, 0.01, 0, 1.7, 2.9, 0.35, 0.65, new double[]{2, 3, 4}, "opt", "5m", 0.65),
            new SymDef("BTCUSD", "crypto", 1, 0.5, 0, 94500, 8200, 420, 900, new double[]{0.05, 0.1, 0.2}, "crypto", "1h", 0.0004, true),
    };

    private static final String[] SESSIONS = {"Pre-Market", "Open Drive", "Morning", "Midday", "Afternoon", "Close", "Overnight"};

    private static double sessionStart(String s) {
        return switch (s) {
            case "Pre-Market" -> 4;
            case "Open Drive" -> 9.5;
            case "Morning" -> 10.5;
            case "Midday" -> 12;
            case "Afternoon" -> 14;
            case "Close" -> 15.5;
            default -> 17; // Overnight
        };
    }

    private static double sessionEnd(String s) {
        return switch (s) {
            case "Pre-Market" -> 9.4;
            case "Open Drive" -> 10.5;
            case "Morning" -> 12;
            case "Midday" -> 14;
            case "Afternoon" -> 15.5;
            case "Close" -> 16.2;
            default -> 23.5; // Overnight
        };
    }

    private static final String[] MISTAKES = {"Moved stop", "Oversized position", "Chased entry", "Revenge trade",
            "Ignored plan", "Early exit", "Late entry", "Overtraded", "Traded into news", "No confirmation"};
    private static final String[] EMOTIONS_PRE = {"Calm", "Prepared", "Focused", "Anxious", "Hesitant", "Confident", "Impatient", "Neutral"};
    private static final String[] EMOTIONS_DUR = {"Composed", "Disciplined", "Neutral", "Nervous", "FOMO", "Hesitant", "Impulsive", "Patient"};
    private static final String[] EMOTIONS_POST = {"Satisfied", "Relieved", "Neutral", "Frustrated", "Regret", "Proud", "Disappointed", "Grateful"};
    private static final String[] MARKET_COND = {"Trending up", "Trending down", "Range-bound", "Choppy", "High volatility", "Low volatility", "News-driven", "Balanced"};

    private static final String[][] TAGS = {
            {"A+ Setup", "#10b981"}, {"B Setup", "#f59e0b"}, {"Followed Plan", "#10b981"},
            {"Let Winner Run", "#10b981"}, {"Partial Exit", "#71717a"}, {"Scalp", "#71717a"},
            {"Swing", "#71717a"}, {"Revenge", "#ef4444"}, {"Overtrade", "#ef4444"},
            {"FOMO", "#ef4444"}, {"Early Exit", "#f59e0b"}, {"Late Entry", "#f59e0b"},
            {"News Trade", "#a1a1aa"}, {"Journal Complete", "#10b981"},
    };

    private static final String[] NOTE_SAMPLES = {
            "Clean setup — waited for the confirmation candle instead of anticipating. Execution matched the playbook to the letter.",
            "Entered slightly early; the level was valid but I did not wait for the retest. Still managed it per plan.",
            "Thesis invalidated quickly and I respected the stop. Loss is a business expense — no damage done.",
            "Sized a touch above plan because conviction was high; correct process would have been same size as always.",
            "Trailed too tight and got shaken out before the real move. The stop belonged under the swing, not the EMA.",
            "Textbook trade. Levels marked pre-session, entry on the trigger, scale-out at 1R, runner to target.",
    };

    private static final int DAYS = 45;

    /* --------------------------------- state --------------------------------- */

    private final TradeRepo tradeRepo;
    private final AccountRepo accountRepo;
    private final ExecutionRepo executionRepo;
    private final PlaybookRepo playbookRepo;
    private final PlaybookRuleRepo playbookRuleRepo;
    private final TagRepo tagRepo;
    private final TradeTagRepo tradeTagRepo;
    private final TradeAttachmentRepo attachmentRepo;
    private final TradeRuleCheckRepo ruleCheckRepo;
    private final NotebookFolderRepo folderRepo;
    private final NotebookNoteRepo noteRepo;
    private final ImportTemplateRepo templateRepo;
    private final WorkspaceKVRepo kvRepo;

    private final boolean seedOnEmpty;

    public WorkspaceSeeder(TradeRepo tradeRepo, AccountRepo accountRepo, ExecutionRepo executionRepo,
                          PlaybookRepo playbookRepo,
                          PlaybookRuleRepo playbookRuleRepo, TagRepo tagRepo, TradeTagRepo tradeTagRepo,
                          TradeAttachmentRepo attachmentRepo, TradeRuleCheckRepo ruleCheckRepo,
                          NotebookFolderRepo folderRepo, NotebookNoteRepo noteRepo,
                          ImportTemplateRepo templateRepo, WorkspaceKVRepo kvRepo,
                          @Value("${app.seed-on-empty:true}") boolean seedOnEmpty) {
        this.tradeRepo = tradeRepo;
        this.accountRepo = accountRepo;
        this.executionRepo = executionRepo;
        this.playbookRepo = playbookRepo;
        this.playbookRuleRepo = playbookRuleRepo;
        this.tagRepo = tagRepo;
        this.tradeTagRepo = tradeTagRepo;
        this.attachmentRepo = attachmentRepo;
        this.ruleCheckRepo = ruleCheckRepo;
        this.folderRepo = folderRepo;
        this.noteRepo = noteRepo;
        this.templateRepo = templateRepo;
        this.kvRepo = kvRepo;
        this.seedOnEmpty = seedOnEmpty;
    }

    /* -------------------------------- helpers -------------------------------- */

    /** Build an Instant from NY wall-clock time (DST-safe via java.time). */
    private static Instant zoned(LocalDate date, int h, int min) {
        return date.atTime(h, min).atZone(TZ).toInstant();
    }

    private static String nyDayKey(Instant t) {
        return t.atZone(TZ).toLocalDate().toString();
    }

    /** Trading style from holding period: Scalp < 30m, Day < 8h, Swing < 7d, Position beyond. */
    private static String styleOf(Instant entry, Instant exit, String cls) {
        if (exit == null) return "crypto".equals(cls) ? "Swing" : "Day Trade";
        double mins = (exit.toEpochMilli() - entry.toEpochMilli()) / 60_000.0;
        if (mins < 30) return "Scalping";
        if (mins < 8 * 60) return "Day Trade";
        if (mins < 7 * 24 * 60) return "Swing";
        return "Position";
    }

    private static String chartOf(String sym) {
        return switch (sym) {
            case "ES" -> "/seed/es-5m.png";
            case "NQ" -> "/seed/nq-15m.png";
            case "CL", "GC" -> "/seed/cl-5m.png";
            case "EURUSD", "GBPUSD" -> "/seed/eurusd-15m.png";
            case "SPY", "AAPL", "SPY 690C", "AAPL 280C" -> "/seed/aapl-daily.png";
            case "BTCUSD" -> "/seed/btc-1h.png";
            default -> null;
        };
    }

    /* ------------------------------- trade seed ------------------------------ */

    private static final class TradeSeed {
        SymDef sym;
        int dayIdx;
        Instant entry;
        Instant exit;
        String side;
        double qty;
        double entryPrice;
        Double exitPrice;
        Double stop;
        Double target;
        Boolean win;
        String session;
        String style;
        int rating;
        String playbookId;
        String setup;
        List<String> mistakesArr;
        List<String> tags;
        String emotionPre;
        String emotionDuring;
        String emotionPost;
        String marketCondition;
        String notes;
        String lessons;
        String mistakesNext;
        double commission;
        double fees;
        double swap;
        double mae;
        double mfe;
        double plannedRisk;
        String status;
        boolean expiredOption;
        String chart;
    }

    /* --------------------------------- runner -------------------------------- */

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!seedOnEmpty) return;
        if (tradeRepo.count() > 0) return; // never wipe an existing workspace
        log.info("Seeding Meridian Desk workspace…");
        seed();
        log.info("Seed complete: trades={} notes={} playbooks={} attachments={} ruleChecks={}",
                tradeRepo.count(), noteRepo.count(), playbookRepo.count(),
                attachmentRepo.count(), ruleCheckRepo.count());
    }

    private void seed() {
        Rng rnd = new Rng(20251107);

        /* accounts */
        Account acctFut = accountRepo.save(new Account("Meridian Prime — Futures", "Tradovate", 75000));
        Account acctFx = accountRepo.save(new Account("Meridian FX Book", "Interactive Brokers", 40000));
        Account acctEq = accountRepo.save(new Account("Meridian Equity & Options", "TD Ameritrade", 60000));
        Account acctCrypto = accountRepo.save(new Account("Meridian Digital Assets", "Coinbase Advanced", 30000));
        Map<String, String> ACCT = Map.of(
                "fut", acctFut.id, "fx", acctFx.id, "eq", acctEq.id, "opt", acctEq.id, "crypto", acctCrypto.id);

        /* playbooks + rules */
        record RuleDef(String category, String text) {
        }
        Map<String, List<RuleDef>> playbooks = new LinkedHashMap<>();
        playbooks.put("Opening Range Breakout", List.of(
                new RuleDef("Market Context", "Overnight inventory is balanced or short — no extreme one-sided positioning"),
                new RuleDef("Market Context", "ES opens within 0.3% of prior day value area"),
                new RuleDef("Market Context", "No FOMC / CPI / NFP scheduled before 10:30 ET"),
                new RuleDef("Entry Triggers", "Price closes outside the 15-minute opening range"),
                new RuleDef("Entry Triggers", "Breakout candle volume > 1.5× 20-bar average"),
                new RuleDef("Risk & Sizing", "Stop beyond the opposite side of the opening range or 1× ATR(5), whichever is tighter"),
                new RuleDef("Risk & Sizing", "Max 0.5% account risk per attempt; max 2 attempts per direction"),
                new RuleDef("Trade Management & Exit", "Take 50% at 1R, move stop to breakeven"),
                new RuleDef("Trade Management & Exit", "Hard flat by 11:30 ET if neither stop nor 2R hit")));
        playbooks.put("VWAP Mean Reversion", List.of(
                new RuleDef("Market Context", "Overnight inventory extreme (long or short)"),
                new RuleDef("Market Context", "Session is rotational — price accepting back inside value"),
                new RuleDef("Entry Triggers", "2m exhaustion wick + delta divergence at 2σ VWAP band"),
                new RuleDef("Risk & Sizing", "Stop beyond the session extreme, risk 0.35% max"),
                new RuleDef("Trade Management & Exit", "Target: VWAP. Scale 60/40."),
                new RuleDef("Trade Management & Exit", "Abort immediately if price makes a new session high/low on volume")));
        playbooks.put("London Session Breakout", List.of(
                new RuleDef("Market Context", "Asian session range compressed (< 40 pips)"),
                new RuleDef("Market Context", "D1 candle closed in direction of trade"),
                new RuleDef("Entry Triggers", "15m close beyond Asian range with follow-through candle"),
                new RuleDef("Entry Triggers", "No UK high-impact news within 30 minutes"),
                new RuleDef("Risk & Sizing", "Stop: other side of Asian range + spread. Risk 0.4%."),
                new RuleDef("Trade Management & Exit", "Move to BE at 1R; take 70% at 1.5R")));
        playbooks.put("Trend Pullback Continuation", List.of(
                new RuleDef("Market Context", "Daily trend up (price > 20D EMA, higher lows)"),
                new RuleDef("Market Context", "Pullback is corrective: declining volume, shallow depth (<38.2% retrace)"),
                new RuleDef("Entry Triggers", "15m bullish rejection at 20 EMA with engulfing close"),
                new RuleDef("Risk & Sizing", "Stop below pullback swing low; risk 0.6%"),
                new RuleDef("Trade Management & Exit", "Trail stop under each new 15m higher low"),
                new RuleDef("Trade Management & Exit", "Exit half into prior high; rest with trail")));
        playbooks.put("Weekly Consolidation Break (Options)", List.of(
                new RuleDef("Market Context", "Weekly range contracting 3+ weeks (inside bars)"),
                new RuleDef("Market Context", "IV rank below 40 — no inflated premium"),
                new RuleDef("Entry Triggers", "Daily close beyond consolidation boundary on above-average volume"),
                new RuleDef("Risk & Sizing", "Premium at risk ≤ 0.75% of account; max 5 contracts"),
                new RuleDef("Trade Management & Exit", "Take profit at 75%+ gain or 5 trading days, whichever first"),
                new RuleDef("Trade Management & Exit", "Cut at 50% premium decay if thesis stagnant")));
        playbooks.put("Crypto Momentum Continuation", List.of(
                new RuleDef("Market Context", "1h/4h EMA stack aligned in trade direction"),
                new RuleDef("Market Context", "Funding rates not extremely crowded (> 0.05% 8h)"),
                new RuleDef("Entry Triggers", "Break of prior 1h swing high/low with volume expansion"),
                new RuleDef("Risk & Sizing", "Risk 0.8% base; pyramid add only after 1R move"),
                new RuleDef("Trade Management & Exit", "Trail stop below 4h EMA21")));

        String[][] playbookMeta = {
                {"Opening Range Breakout",
                        "Trade the first 15-minute opening range break with volume confirmation on index futures. Capitalize on initial balance expansion during the first hour.",
                        "15m opening range (9:30–9:45 ET) → breakout with delta/volume confirmation → continuation into 10:30",
                        "ES, NQ", "5m, 15m", "Open Drive", "0.5", "Day Trading"},
                {"VWAP Mean Reversion",
                        "Fade stretched moves back to session VWAP when overnight inventory is extreme and value is building away from price.",
                        "Price 2σ+ from VWAP with decaying momentum → fade back to VWAP band",
                        "ES", "2m, 5m", "Morning, Midday", "0.35", "Day Trading"},
                {"London Session Breakout",
                        "Asian-range breakout during London open on majors, filtered by prior-day directional bias.",
                        "Asian range < 40 pips → London open breakout in direction of D1 trend → measured move target",
                        "EURUSD, GBPUSD", "15m, 1H", "Pre-Market", "0.4", "Day Trading"},
                {"Trend Pullback Continuation",
                        "Join established multi-day trends on energy/metals/tech futures via first pullback to the 20-EMA on 15m.",
                        "Higher-timeframe trend intact → 15m pullback to 20 EMA → rejection wick entry → continuation",
                        "CL, GC, NQ", "15m, 1H", "Morning, Afternoon", "0.6", "Swing / Intraday"},
                {"Weekly Consolidation Break (Options)",
                        "Buy weekly ATM calls/puts on tight weekly consolidations in mega-cap names ahead of continuation moves.",
                        "3+ inside weekly bars contracting range → buy ATM weekly option on daily close through range high/low",
                        "SPY, AAPL options", "Daily", "Close", "0.75", "Swing"},
                {"Crypto Momentum Continuation",
                        "Ride BTC hourly momentum expansions with pyramid adds, respecting funding and liquidation clusters.",
                        "1h EMA stack aligned → breakout of prior 1h high on volume → ride with trailing stop",
                        "BTCUSD", "1H, 4H", "Overnight", "0.8", "Swing"},
        };

        Map<String, Playbook> pbByName = new LinkedHashMap<>();
        int mi = 0;
        for (Map.Entry<String, List<RuleDef>> e : playbooks.entrySet()) {
            String[] meta = playbookMeta[mi++];
            Playbook p = new Playbook(e.getKey(), meta[1], meta[2], meta[3], meta[4], meta[5],
                    Double.parseDouble(meta[6]), meta[7]);
            playbookRepo.save(p);
            int order = 0;
            for (RuleDef r : e.getValue()) {
                PlaybookRule pr = new PlaybookRule();
                pr.playbookId = p.id;
                pr.category = r.category();
                pr.text = r.text();
                pr.sortOrder = order++;
                playbookRuleRepo.save(pr);
            }
            pbByName.put(e.getKey(), p);
        }

        Map<String, List<String>> pbByClass = Map.of(
                "future", List.of("Opening Range Breakout", "VWAP Mean Reversion", "Trend Pullback Continuation"),
                "forex", List.of("London Session Breakout"),
                "equity", List.of("Opening Range Breakout", "Trend Pullback Continuation"),
                "option", List.of("Weekly Consolidation Break (Options)"),
                "crypto", List.of("Crypto Momentum Continuation"));

        /* tags */
        Map<String, String> tagIds = new LinkedHashMap<>();
        for (String[] t : TAGS) {
            Tag tag = new Tag();
            tag.name = t[0];
            tag.color = t[1];
            tagRepo.save(tag);
            tagIds.put(t[0], tag.id);
        }

        /* notebook folders */
        NotebookFolder fJournal = folder("Daily Journal", "CalendarDays", 0, true);
        NotebookFolder fTrade = folder("Trade Notes", "LineChart", 1, true);
        NotebookFolder fRecap = folder("Sessions Recap", "NotebookPen", 2, true);
        NotebookFolder fMine = folder("My Notes", "FolderOpen", 3, true);
        folder("Research & Ideas", "Lightbulb", 4, false);

        /* import templates */
        ImportTemplate t1 = new ImportTemplate();
        t1.name = "Tradovate — Futures Round-Trip";
        t1.broker = "Tradovate";
        t1.mapping = Json.write(Map.of("symbol", "Symbol", "side", "Action", "quantity", "Quantity",
                "entryPrice", "Price", "entryTime", "DateTime", "commission", "Commission", "strategy", "Tags"));
        templateRepo.save(t1);
        ImportTemplate t2 = new ImportTemplate();
        t2.name = "IBKR Flex — FX Fills";
        t2.broker = "Interactive Brokers";
        t2.mapping = Json.write(Map.of("symbol", "symbol", "side", "buySell", "quantity", "quantity",
                "entryPrice", "price", "entryTime", "dateTime", "commission", "commission"));
        templateRepo.save(t2);

        /* workspace settings */
        WorkspaceKV settings = new WorkspaceKV();
        settings.key = "settings";
        settings.value = Json.write(Map.of(
                "timezone", "America/New_York",
                "revengeTradeWindowMin", 30,
                "maxTradesPerDay", 4,
                "defaultAccountId", acctFut.id,
                "weeklyReviewDay", "Sunday",
                "checklist", List.of(
                        "Markets reviewed pre-session",
                        "Key levels drawn",
                        "Risk limits set in platform",
                        "Playbook scenarios reviewed",
                        "No trading during news blackout")));
        kvRepo.save(settings);

        /* ---------------------------- trade generation --------------------------- */
        LocalDate today = LocalDate.now(TZ);
        Map<String, double[]> anchors = new LinkedHashMap<>();
        for (SymDef s : SYMS) {
            double[] arr = new double[DAYS + 1];
            double p = s.base();
            for (int d = 0; d <= DAYS; d++) {
                p += (s.drift() / DAYS) * rnd.rf(0.3, 1.7);
                arr[d] = p;
            }
            anchors.put(s.sym(), arr);
        }

        List<TradeSeed> trades = new ArrayList<>();

        for (int dayIdx = 0; dayIdx <= DAYS; dayIdx++) {
            LocalDate date = today.minusDays(DAYS - dayIdx);
            DayOfWeek dow = date.getDayOfWeek();
            boolean isWeekend = dow == DayOfWeek.SUNDAY || dow == DayOfWeek.SATURDAY;
            boolean isRecent = dayIdx >= DAYS - 7;

            int n;
            if (dayIdx == DAYS) n = 2;
            else if (isRecent) n = rnd.ri(2, 4);
            else if (isWeekend) n = rnd.chance(0.5) ? 1 : 0;
            else n = rnd.chance(0.18) ? 0 : rnd.chance(0.5) ? 1 : 2;

            for (int k = 0; k < n; k++) {
                // symbol weighting: futures heavier
                double[] weights = {2.2, 1.4, 1.1, 0.7, 1.2, 0.7, 0.8, 0.7, 0.8, 0.6, 0.9};
                double total = 0;
                for (double w : weights) total += w;
                double roll = rnd.next() * total;
                int si = 0;
                for (int i = 0; i < SYMS.length; i++) {
                    roll -= weights[i];
                    if (roll <= 0) {
                        si = i;
                        break;
                    }
                }
                SymDef s = SYMS[si];
                if (isWeekend && !s.weekend()) continue;
                trades.add(buildTrade(rnd, s, anchors, dayIdx, today, dayIdx == DAYS && k == 0, false, pbByName, pbByClass));
            }
        }
        // one expired option + one additional open position
        SymDef optSym = Arrays.stream(SYMS).filter(s -> "option".equals(s.cls())).findFirst().orElseThrow();
        trades.add(buildTrade(rnd, optSym, anchors, DAYS - 9, today, false, true, pbByName, pbByClass));
        SymDef btcSym = Arrays.stream(SYMS).filter(s -> "BTCUSD".equals(s.sym())).findFirst().orElseThrow();
        trades.add(buildTrade(rnd, btcSym, anchors, DAYS - 1, today, true, false, pbByName, pbByClass));

        /* insert trades */
        List<Map<String, Object>> inserted = new ArrayList<>();
        for (TradeSeed t : trades) {
            Trade tr = new Trade();
            tr.accountId = ACCT.get(t.sym.acct());
            tr.symbol = t.sym.sym();
            tr.instrumentClass = t.sym.cls();
            tr.side = t.side;
            tr.quantity = t.qty;
            tr.multiplier = t.sym.mult();
            tr.tickSize = t.sym.tick();
            tr.pipSize = t.sym.pip();
            tr.entryPrice = t.entryPrice;
            tr.exitPrice = t.exitPrice;
            tr.stopLoss = t.stop;
            tr.takeProfit = t.target;
            tr.entryTime = t.entry;
            tr.exitTime = t.exit;
            tr.commission = t.commission;
            tr.fees = t.fees;
            tr.swap = t.swap;
            tr.status = t.status;
            tr.playbookId = t.playbookId;
            tr.session = t.session;
            tr.style = t.style;
            tr.rating = t.rating;
            tr.setup = t.setup;
            tr.mistakes = Json.write(t.mistakesArr);
            tr.marketCondition = t.marketCondition;
            tr.timeframe = t.sym.tf();
            tr.emotionPre = t.emotionPre;
            tr.emotionDuring = t.emotionDuring;
            tr.emotionPost = t.emotionPost;
            tr.lessons = t.lessons;
            tr.mistakesNext = t.mistakesNext;
            tr.notes = t.notes;
            tr.expiredOption = t.expiredOption;
            tr.mae = t.mae;
            tr.mfe = t.mfe;
            tr.plannedRisk = t.plannedRisk;
            tradeRepo.save(tr);

            // executions
            executionRepo.save(new Execution(tr.id, t.entry, "LONG".equals(t.side) ? "BUY" : "SELL",
                    t.entryPrice, t.qty, "ENTRY", "Initial fill"));
            if (t.exit != null && "CLOSED".equals(t.status)) {
                boolean partial = Boolean.TRUE.equals(t.win) && rnd.chance(0.35);
                if (partial) {
                    double halfQty = Math.max(1, Math.round(t.qty / 2.0));
                    double firstExit = Rng.round((t.exitPrice + t.entryPrice) / 2, 2);
                    executionRepo.save(new Execution(tr.id, t.exit.minusSeconds(5 * 60),
                            "LONG".equals(t.side) ? "SELL" : "BUY", firstExit, halfQty, "PARTIAL", "Scale at 1R"));
                    executionRepo.save(new Execution(tr.id, t.exit, "LONG".equals(t.side) ? "SELL" : "BUY",
                            t.exitPrice, t.qty - halfQty, "EXIT", "Runner exit"));
                } else {
                    String kind = Boolean.FALSE.equals(t.win) && rnd.chance(0.5) ? "STOP" : "EXIT";
                    executionRepo.save(new Execution(tr.id, t.exit, "LONG".equals(t.side) ? "SELL" : "BUY",
                            t.exitPrice, t.qty, kind, Boolean.FALSE.equals(t.win) ? "Stop respected" : "Target/management exit"));
                }
            }

            // tags
            for (String name : t.tags) {
                String tagId = tagIds.get(name);
                if (tagId != null) {
                    try {
                        tradeTagRepo.save(new TradeTag(tr.id, tagId));
                    } catch (Exception ignored) {
                        /* duplicate link */
                    }
                }
            }

            // chart attachment
            if (t.chart != null) {
                TradeAttachment att = new TradeAttachment();
                att.tradeId = tr.id;
                att.name = t.sym.sym() + " " + t.sym.tf() + " — " + t.session;
                att.mimeType = "image/png";
                att.size = 0;
                att.data = t.chart;
                attachmentRepo.save(att);
            }

            // rule checks
            if (t.playbookId != null) {
                for (PlaybookRule r : playbookRuleRepo.findByPlaybookIdOrderBySortOrderAsc(t.playbookId)) {
                    TradeRuleCheck c = new TradeRuleCheck();
                    c.tradeId = tr.id;
                    c.ruleId = r.id;
                    c.passed = Boolean.FALSE.equals(t.win) ? rnd.chance(0.62) : rnd.chance(0.93);
                    ruleCheckRepo.save(c);
                }
            }

            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("id", tr.id);
            rec.put("seed", t);
            inserted.add(rec);
        }

        /* linked trade notes for a few recent closed trades */
        List<Map<String, Object>> recentClosed = inserted.stream()
                .filter(x -> "CLOSED".equals(((TradeSeed) x.get("seed")).status))
                .filter(x -> ((TradeSeed) x.get("seed")).dayIdx >= DAYS - 10)
                .limit(5)
                .toList();
        int noteIdx = 0;
        for (Map<String, Object> rec : recentClosed) {
            TradeSeed t = (TradeSeed) rec.get("seed");
            String tradeId = (String) rec.get("id");
            NotebookNote n = new NotebookNote();
            n.folderId = fTrade.id;
            n.title = t.sym.sym() + " " + t.side + " — Post-Mortem";
            n.kind = "trade";
            n.isFavorite = noteIdx == 0;
            n.tradeId = tradeId;
            n.contentHtml = "<h2>Trade Review — " + t.sym.sym() + " " + t.side + "</h2><p><b>Setup:</b> " + t.setup
                    + " · <b>Style:</b> " + t.style + " · <b>Session:</b> " + t.session + " · <b>Rating:</b> "
                    + t.rating + "/5</p><p>" + (t.notes.isEmpty() ? "Execution reviewed against the playbook checklist below." : t.notes)
                    + "</p><ul><li>Entry process " + (Boolean.TRUE.equals(t.win) ? "followed" : "partially deviated from")
                    + " plan</li><li>" + (t.lessons.isEmpty() ? "No structural lesson recorded — keep monitoring repeat behaviour." : t.lessons)
                    + "</li></ul>";
            n.plain = "Trade Review " + t.sym.sym();
            noteRepo.save(n);
            noteIdx++;
        }

        /* daily journals + session recaps */
        List<TradeSeed> journalDays = inserted.stream()
                .map(x -> (TradeSeed) x.get("seed"))
                .filter(s -> !"OPEN".equals(s.status))
                .sorted((a, b) -> Long.compare(b.entry.toEpochMilli(), a.entry.toEpochMilli()))
                .toList();
        Set<String> seenDays = new HashSet<>();
        int journals = 0;
        for (TradeSeed s : journalDays) {
            if (journals >= 8) break;
            String key = s.entry.toString().substring(0, 10);
            if (seenDays.contains(key)) continue;
            seenDays.add(key);
            String dayKey = nyDayKey(s.entry);
            NotebookNote n = new NotebookNote();
            n.folderId = fJournal.id;
            n.title = "Daily Journal — " + dayKey;
            n.kind = "daily";
            n.dayDate = dayKey;
            n.isFavorite = journals == 0;
            n.contentHtml = "<h2>Session Journal — " + dayKey + "</h2><h3>Pre-Market</h3><p>Reviewed overnight inventory, marked value area and composite key levels. Economic calendar checked — "
                    + (rnd.chance(0.5) ? "no high-impact releases during RTH" : "watching the 10:00 ET data")
                    + ".</p><h3>During Session</h3><p>Executed only A/A- setups from the playbooks. Sizing consistent with risk model.</p><h3>Post-Session</h3><p>Journaling complete, screenshots attached to each trade, tomorrow's levels already drafted.</p>";
            n.plain = "Session journal " + dayKey;
            n.sessionLog = Json.write(List.of(
                    Map.of("t", "08:30", "text", "Levels marked, playbook scenarios reviewed"),
                    Map.of("t", "09:30", "text", "RTH open — observing first 15 minutes"),
                    Map.of("t", "11:30", "text", "Lunch break — flat, no positions"),
                    Map.of("t", "16:00", "text", "Journal + screenshots complete")));
            noteRepo.save(n);
            journals++;
        }

        note(fRecap.id, "Weekly Recap — Discipline Focus", "recap", true, null, false,
                "<h2>Weekly Recap</h2><p>Focus of the week: <b>process over P&L</b>.</p><h3>What Worked</h3><ul><li>Waiting for the 15m opening range to complete before entries</li><li>Taking the 1R partial without hesitation</li><li>Stopping for the day after 3 trades</li></ul><h3>What Needs Work</h3><ul><li>One revenge sequence after the first stop-out</li><li>Options entries slightly oversized vs playbook risk</li></ul><h3>Next Week Commitments</h3><p>Max 3 trades/day, zero trades outside playbook contexts, screenshots before entry.</p>",
                "Weekly recap discipline focus", null);
        note(fMine.id, "Playbook Refinement Notes", "note", false, null, false,
                "<h2>Ideas Under Research</h2><ul><li>ORB success rate improves when overnight inventory is short — track this filter explicitly next month.</li><li>VWAP fades work best when VIX term structure is in contango.</li><li>Consider cutting crypto size during funding spikes above 0.08%.</li></ul>",
                "Playbook refinement notes", null);
        note(fMine.id, "Template — Daily Review", "note", false, null, true,
                "<h2>Daily Review</h2><h3>Pre-Session Prep</h3><p>[Levels, catalysts, bias]</p><h3>Execution Quality</h3><p>[Adherence to playbook, sizing, timing]</p><h3>Emotional State</h3><p>[Calm / tilted / neutral — triggers]</p><h3>One Improvement for Tomorrow</h3><p>[Single actionable item]</p>",
                "Daily review template", null);
        note(fMine.id, "Template — Trade Post-Mortem", "note", false, null, true,
                "<h2>Trade Post-Mortem</h2><p><b>Symbol / Direction / Date:</b> [ ]</p><h3>Thesis</h3><p>[Why was this trade supposed to work?]</p><h3>Execution vs Plan</h3><p>[Deviations]</p><h3>Outcome & R</h3><p>[Result]</p><h3>Lesson</h3><p>[Repeatable takeaway]</p>",
                "Trade post-mortem template", null);
        note(fMine.id, "Template — Session Log", "note", false, null, true,
                "<h2>Session Log</h2><p>Timestamped entries captured during the session. Keep it short and factual.</p>",
                "Session log template",
                Json.write(List.of(Map.of("t", "—", "text", "[timestamped entries added during session]"))));
    }

    /**
     * Port of buildTrade(): one deterministic seeded trade for a symbol/day,
     * with optional forceOpen / forceExpired flags.
     */
    private TradeSeed buildTrade(Rng rnd, SymDef s, Map<String, double[]> anchors, int dayIdx,
                                 LocalDate today, boolean forceOpen, boolean forceExpired,
                                 Map<String, Playbook> pbByName, Map<String, List<String>> pbByClass) {
        TradeSeed t = new TradeSeed();
        LocalDate date = today.minusDays(DAYS - dayIdx);
        String sess = "crypto".equals(s.cls())
                ? rnd.pick(new String[]{"Overnight", "Morning", "Midday", "Afternoon"})
                : rnd.pick(Arrays.stream(SESSIONS).filter(x -> !"Overnight".equals(x)).toArray(String[]::new));
        double h0 = sessionStart(sess);
        double h1 = sessionEnd(sess);
        int startH = (int) Math.floor(rnd.rf(h0, Math.max(h0 + 0.2, h1 - 0.5)));
        int startM = rnd.ri(0, 59);
        t.entry = zoned(date, startH, startM);
        t.side = rnd.chance(0.56) ? "LONG" : "SHORT";
        t.qty = s.qty()[rnd.ri(0, s.qty().length - 1)];
        int decimals = s.tick() < 0.1 ? 5 : 2;
        double dayPrice = anchors.get(s.sym())[dayIdx];
        t.entryPrice = Rng.round(dayPrice * (1 + rnd.rf(-0.002, 0.002)), decimals);
        double stopDist = rnd.rf(s.stop0(), s.stop1());
        int dir = "LONG".equals(t.side) ? 1 : -1;

        // recency bias: recent week performs better
        double winProb = dayIdx >= DAYS - 7 ? 0.56 : 0.46;
        Boolean win = (forceOpen || forceExpired) ? null : rnd.chance(winProb);

        Instant exit = null;
        Double exitPrice = null;
        double rMult = 0;
        if (forceOpen) {
            exit = null;
            exitPrice = null;
        } else if (forceExpired) {
            int holdH = rnd.ri(18, 72);
            exit = t.entry.plusSeconds(holdH * 3600L);
            exitPrice = 0.05;
            rMult = -1;
        } else {
            // hold profile → drives the Style taxonomy (crypto & some equities
            // take multi-day swing / position holds kept inside the past window)
            boolean multiDay = dayIdx <= DAYS - 10
                    && (("crypto".equals(s.cls()) && rnd.chance(0.85)) || ("equity".equals(s.cls()) && rnd.chance(0.12)));
            int holdMin;
            if (multiDay) {
                holdMin = rnd.ri(2, 9) * 24 * 60;
            } else if ("1h".equals(s.tf())) {
                holdMin = rnd.ri(60, 480);
            } else if ("15m".equals(s.tf())) {
                holdMin = rnd.chance(0.3) ? rnd.ri(15, 28) : rnd.ri(20, 220);
            } else {
                holdMin = rnd.chance(0.35) ? rnd.ri(4, 25) : rnd.ri(6, 150);
            }
            exit = t.entry.plusSeconds(holdMin * 60L);
            rMult = win ? rnd.rf(0.65, 2.9) * (rnd.chance(0.08) ? 1.45 : 1) : -rnd.rf(0.35, 1.12);
            exitPrice = Rng.round(t.entryPrice + dir * stopDist * rMult, decimals);
        }

        t.win = win;
        t.exit = exit;
        t.exitPrice = exitPrice;
        t.stop = Rng.round(t.entryPrice - dir * stopDist, decimals);
        t.target = Rng.round(t.entryPrice + dir * stopDist * 2, decimals);
        t.plannedRisk = Rng.round(stopDist * t.qty * s.mult(), 2);

        double gross = exitPrice != null ? (exitPrice - t.entryPrice) * dir * t.qty * s.mult() : 0;
        double mfe = (Boolean.TRUE.equals(win) || forceOpen)
                ? Math.abs(gross) * rnd.rf(1.05, 1.55) + t.plannedRisk * rnd.rf(0.05, 0.3)
                : t.plannedRisk * rnd.rf(0.1, 0.75);
        double mae = Boolean.TRUE.equals(win) ? t.plannedRisk * rnd.rf(0.1, 0.6)
                : Math.abs(gross) * rnd.rf(1.02, 1.35);

        List<String> mistakesArr = new ArrayList<>();
        if (Boolean.FALSE.equals(win) && rnd.chance(0.45)) mistakesArr.add(rnd.pick(MISTAKES));
        if (Boolean.FALSE.equals(win) && rnd.chance(0.18)) {
            String candidate = rnd.pick(MISTAKES);
            if (!mistakesArr.contains(candidate)) mistakesArr.add(candidate);
        }
        if (Boolean.TRUE.equals(win) && rnd.chance(0.12)) {
            mistakesArr.add(rnd.pick(new String[]{"Early exit", "Late entry", "Oversized position"}));
        }

        List<String> tags = new ArrayList<>();
        double adherence = Boolean.TRUE.equals(win) ? rnd.next() : rnd.next() * 0.8;
        if (adherence > 0.55) tags.add("Followed Plan");
        if (Boolean.TRUE.equals(win) && rMult > 2.4) tags.add("Let Winner Run");
        if (rMult > 0 && rMult < 0.8 && Boolean.TRUE.equals(win)) tags.add("Early Exit");
        if (mistakesArr.contains("Revenge trade")) tags.add("Revenge");
        if (mistakesArr.contains("Overtraded")) tags.add("Overtrade");
        if (rnd.chance(0.1)) tags.add("FOMO");
        boolean heldUnder30 = exit != null && exit.toEpochMilli() - t.entry.toEpochMilli() < 30 * 60_000L;
        if ("option".equals(s.cls()) || heldUnder30) tags.add("Scalp");
        if ("crypto".equals(s.cls())) tags.add("Swing");
        if (rnd.chance(0.35)) tags.add(rnd.chance(0.5) ? "A+ Setup" : "B Setup");

        t.sym = s;
        t.dayIdx = dayIdx;
        t.playbookId = rnd.chance(0.85) ? byName(pbByName, pbByClass, s.cls(), rnd) : null;
        t.rating = Math.max(1, Math.min(5, Boolean.TRUE.equals(win) ? rnd.ri(3, 5) : rnd.ri(1, 4)));
        t.session = sess;
        t.style = styleOf(t.entry, exit, s.cls());
        t.setup = rnd.pick(new String[]{"Opening range break", "VWAP 2σ fade", "EMA pullback continuation",
                "Asian range breakout", "Weekly consolidation break", "Momentum continuation", "Failed breakout reversal"});
        t.mistakesArr = mistakesArr;
        t.tags = tags;
        t.emotionPre = rnd.pick(EMOTIONS_PRE);
        t.emotionDuring = rnd.pick(EMOTIONS_DUR);
        t.emotionPost = rnd.pick(EMOTIONS_POST);
        t.marketCondition = rnd.pick(MARKET_COND);
        t.notes = rnd.chance(0.55) ? rnd.pick(NOTE_SAMPLES) : "";
        t.lessons = Boolean.TRUE.equals(win)
                ? (rnd.chance(0.4) ? "Patience at the level was the edge. Wait for the same trigger next time." : "")
                : rnd.chance(0.65) ? rnd.pick(new String[]{
                        "Do not widen stops — the first stop is the best stop.",
                        "Skip trades when the session context does not match the playbook.",
                        "Size down after a loss instead of up.",
                        "Wait for the retest; anticipation costs money."}) : "";
        t.mistakesNext = Boolean.FALSE.equals(win) && rnd.chance(0.5) ? rnd.pick(new String[]{
                "No revenge trades within 30 minutes of a loss.",
                "Cap at 3 trades per session.",
                "Only A+ setups on option Fridays.",
                "Take the partial at 1R without exception."}) : "";
        t.commission = Rng.round(s.commPerUnit() * t.qty * 2, 2);
        t.fees = Rng.round(rnd.chance(0.3) ? rnd.rf(0.5, 4) : 0, 2);
        t.swap = "forex".equals(s.cls()) && rnd.chance(0.5) ? Rng.round(rnd.rf(-3.5, 1.2), 2) : 0;
        t.mae = Rng.round(mae, 2);
        t.mfe = Rng.round(mfe, 2);
        t.status = forceOpen ? "OPEN" : forceExpired ? "EXPIRED" : "CLOSED";
        t.expiredOption = forceExpired;
        t.chart = rnd.chance(0.55) ? chartOf(s.sym()) : null;
        return t;
    }

    private static String byName(Map<String, Playbook> pbByName, Map<String, List<String>> pbByClass,
                                 String cls, Rng rnd) {
        List<String> names = pbByClass.get(cls);
        String name = names.get((int) Math.floor(rnd.next() * names.size()));
        return pbByName.get(name).id;
    }

    private NotebookFolder folder(String name, String icon, int sortOrder, boolean isSystem) {
        NotebookFolder f = new NotebookFolder();
        f.name = name;
        f.icon = icon;
        f.sortOrder = sortOrder;
        f.isSystem = isSystem;
        return folderRepo.save(f);
    }

    private void note(String folderId, String title, String kind, boolean isFavorite,
                      String dayDate, boolean isTemplate, String contentHtml, String plain, String sessionLog) {
        NotebookNote n = new NotebookNote();
        n.folderId = folderId;
        n.title = title;
        n.kind = kind;
        n.isFavorite = isFavorite;
        n.dayDate = dayDate;
        n.isTemplate = isTemplate;
        n.contentHtml = contentHtml;
        n.plain = plain;
        n.sessionLog = sessionLog == null ? "[]" : sessionLog;
        noteRepo.save(n);
    }
}
