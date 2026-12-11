package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/** LAYER 13 — JPA port of the Prisma `BackupRecord` model (recovery readiness). */
@Entity
@Table(name = "BackupRecord", indexes = @Index(name = "idx_backup_createdAt", columnList = "createdAt"))
public class BackupRecord {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String filename;

    @Column(nullable = false)
    public int sizeBytes = 0;

    @Column(nullable = false)
    public String kind = "manual";

    @Column(nullable = false)
    public Instant createdAt = Instant.now();
}
