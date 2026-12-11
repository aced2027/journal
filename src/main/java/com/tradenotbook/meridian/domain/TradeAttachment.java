package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** JPA port of the Prisma `TradeAttachment` model (chart screenshots, base64 data URLs). */
@Entity
@Table(name = "TradeAttachment")
public class TradeAttachment {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String tradeId;

    public String name;

    public String mimeType;

    @Column(nullable = false)
    public int size = 0;

    @Column(nullable = false, length = 10000000)
    public String data = "";

    @Column(nullable = false)
    public Instant createdAt = Instant.now();
}
