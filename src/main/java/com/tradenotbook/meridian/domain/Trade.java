package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * JPA port of the Prisma `Trade` model — the journal's central record.
 * Related rows (executions, tags, attachments, rule checks) are fetched
 * explicitly by the service layer.
 */
@Entity
@Table(name = "Trade", indexes = {
        @Index(name = "idx_trade_entryTime", columnList = "entryTime"),
        @Index(name = "idx_trade_account_entryTime", columnList = "accountId, entryTime"),
        @Index(name = "idx_trade_symbol", columnList = "symbol"),
        @Index(name = "idx_trade_status", columnList = "status"),
})
public class Trade {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String accountId;

    public String symbol;

    @Column(nullable = false)
    public String instrumentClass = "future";

    public String side;

    public double quantity;

    @Column(nullable = false)
    public double multiplier = 1;

    @Column(nullable = false)
    public double tickSize = 0.01;

    @Column(nullable = false)
    public double pipSize = 0;

    public double entryPrice;

    public Double exitPrice;

    public Double stopLoss;

    public Double takeProfit;

    public Instant entryTime;

    public Instant exitTime;

    @Column(nullable = false)
    public double commission = 0;

    @Column(nullable = false)
    public double fees = 0;

    @Column(nullable = false)
    public double swap = 0;

    @Column(nullable = false)
    public String status = "CLOSED";

    public String playbookId;

    @Column(nullable = false)
    public String session = "Regular";

    @Column(nullable = false)
    public String style = "";

    @Column(nullable = false)
    public int rating = 3;

    @Column(nullable = false)
    public String setup = "";

    @Column(nullable = false)
    public String mistakes = "[]";

    @Column(nullable = false)
    public String marketCondition = "";

    @Column(nullable = false)
    public String timeframe = "";

    @Column(nullable = false)
    public String emotionPre = "";

    @Column(nullable = false)
    public String emotionDuring = "";

    @Column(nullable = false)
    public String emotionPost = "";

    @Column(nullable = false)
    public String lessons = "";

    @Column(nullable = false)
    public String mistakesNext = "";

    @Column(nullable = false)
    public String notes = "";

    @Column(nullable = false)
    public boolean expiredOption = false;

    @Column(nullable = false)
    public double mae = 0;

    @Column(nullable = false)
    public double mfe = 0;

    @Column(nullable = false)
    public double plannedRisk = 0;

    @Column(nullable = false)
    public Instant createdAt = Instant.now();

    @Column(nullable = false)
    public Instant updatedAt = Instant.now();
}
