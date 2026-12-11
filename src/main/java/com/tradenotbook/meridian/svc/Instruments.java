package com.tradenotbook.meridian.svc;

import java.util.List;

/**
 * Meridian Desk — instrument catalog (port of src/lib/meridian/instruments.ts)
 * used by the Log Trade modal and the import pipeline to prefill
 * multiplier / tick / pip conventions.
 */
public final class Instruments {

    public record Preset(String symbol, String label, String cls, double multiplier,
                         double tickSize, double pipSize) {
    }

    public static final List<Preset> PRESETS = List.of(
            new Preset("ES", "E-mini S&P 500", "future", 50, 0.25, 0),
            new Preset("NQ", "E-mini Nasdaq 100", "future", 20, 0.25, 0),
            new Preset("CL", "Crude Oil", "future", 1000, 0.01, 0),
            new Preset("GC", "Gold", "future", 100, 0.1, 0),
            new Preset("EURUSD", "Euro / USD", "forex", 100000, 0.00001, 0.0001),
            new Preset("GBPUSD", "Pound / USD", "forex", 100000, 0.00001, 0.0001),
            new Preset("SPY", "SPDR S&P 500 ETF", "equity", 1, 0.01, 0),
            new Preset("AAPL", "Apple Inc.", "equity", 1, 0.01, 0),
            new Preset("TSLA", "Tesla Inc.", "equity", 1, 0.01, 0),
            new Preset("BTCUSD", "Bitcoin", "crypto", 1, 0.5, 0),
            new Preset("ETHUSD", "Ethereum", "crypto", 1, 0.5, 0));

    private Instruments() {
    }

    public static Preset lookup(String symbol) {
        String s = symbol.trim().toUpperCase();
        for (Preset p : PRESETS) {
            if (p.symbol().equals(s)) return p;
        }
        return null;
    }

    public static final List<String> TIMEFRAME_OPTIONS =
            List.of("1m", "2m", "5m", "15m", "30m", "1h", "4h", "Daily", "Weekly");

    public static final List<String> SETUP_OPTIONS = List.of(
            "Opening range break",
            "VWAP 2σ fade",
            "EMA pullback continuation",
            "Asian range breakout",
            "Weekly consolidation break",
            "Momentum continuation",
            "Failed breakout reversal",
            "Gap fill",
            "Trend day pullback");
}
