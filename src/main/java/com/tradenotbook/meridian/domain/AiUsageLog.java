package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * LAYER 3/12 — JPA port of the Prisma `AiUsageLog` model:
 * AI usage & cost per request (who/what drives the AI bill).
 */
@Entity
@Table(name = "AiUsageLog", indexes = {
        @Index(name = "idx_aiusage_createdAt", columnList = "createdAt"),
        @Index(name = "idx_aiusage_route_createdAt", columnList = "route, createdAt"),
})
public class AiUsageLog {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    @Column(nullable = false)
    public String requestId = "";

    public String route;

    public String model;

    @Column(nullable = false)
    public int promptChars = 0;

    @Column(nullable = false)
    public int completionChars = 0;

    @Column(nullable = false)
    public int latencyMs = 0;

    @Column(nullable = false)
    public double estCostUsd = 0;

    @Column(nullable = false)
    public boolean success = true;

    public String errorKind;

    @Column(nullable = false)
    public boolean cached = false;

    @Column(nullable = false)
    public Instant createdAt = Instant.now();
}
