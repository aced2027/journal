package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Index;

import java.time.Instant;

/** JPA port of the Prisma `Account` model. */
@Entity
@Table(name = "Account", indexes = @Index(name = "idx_account_created", columnList = "createdAt"))
public class Account {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String name;

    @Column(nullable = false)
    public String broker = "";

    @Column(nullable = false)
    public String currency = "USD";

    @Column(nullable = false)
    public double startingBalance = 25000;

    @Column(nullable = false)
    public boolean isActive = true;

    @Column(nullable = false)
    public Instant createdAt = Instant.now();

    public Account() {
    }

    public Account(String name, String broker, double startingBalance) {
        this.name = name;
        this.broker = broker;
        this.startingBalance = startingBalance;
        this.createdAt = Instant.now();
    }
}
