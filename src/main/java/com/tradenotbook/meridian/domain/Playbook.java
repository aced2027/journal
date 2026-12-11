package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA port of the Prisma `Playbook` model (trading strategy with rules).
 * Child rules are fetched explicitly by the service layer — no object
 * relations, which keeps JSON payloads and cascade deletes predictable.
 */
@Entity
@Table(name = "Playbook")
public class Playbook {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String name;

    @Column(nullable = false)
    public String description = "";

    @Column(nullable = false)
    public String setup = "";

    @Column(nullable = false)
    public String instruments = "";

    @Column(nullable = false)
    public String timeframes = "";

    @Column(nullable = false)
    public String sessions = "";

    @Column(nullable = false)
    public double riskPerTrade = 1.0;

    @Column(nullable = false)
    public String category = "Discretionary";

    @Column(nullable = false)
    public boolean isActive = true;

    @Column(nullable = false)
    public Instant createdAt = Instant.now();

    public Playbook() {
    }

    public Playbook(String name, String description, String setup, String instruments, String timeframes,
                    String sessions, double riskPerTrade, String category) {
        this.name = name;
        this.description = description;
        this.setup = setup;
        this.instruments = instruments;
        this.timeframes = timeframes;
        this.sessions = sessions;
        this.riskPerTrade = riskPerTrade;
        this.category = category;
    }
}
