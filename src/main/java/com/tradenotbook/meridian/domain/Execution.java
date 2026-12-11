package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/** JPA port of the Prisma `Execution` model (fill ledger per trade). */
@Entity
@Table(name = "Execution", indexes = @Index(name = "idx_execution_trade_time", columnList = "tradeId, time"))
public class Execution {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String tradeId;

    public Instant time;

    public String side;

    public double price;

    public double quantity;

    @Column(nullable = false)
    public String kind = "ENTRY";

    @Column(nullable = false)
    public String note = "";

    /** sha256 dedupe key used by the import pipeline. */
    public String dedupeHash;

    public Execution() {
    }

    public Execution(String tradeId, Instant time, String side, double price, double quantity, String kind, String note) {
        this(tradeId, time, side, price, quantity, kind, note, null);
    }

    public Execution(String tradeId, Instant time, String side, double price, double quantity,
                     String kind, String note, String dedupeHash) {
        this.tradeId = tradeId;
        this.time = time;
        this.side = side;
        this.price = price;
        this.quantity = quantity;
        this.kind = kind;
        this.note = note;
        this.dedupeHash = dedupeHash;
    }
}
