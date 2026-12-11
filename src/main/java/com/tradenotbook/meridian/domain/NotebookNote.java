package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/** JPA port of the Prisma `NotebookNote` model. */
@Entity
@Table(name = "NotebookNote", indexes = {
        @Index(name = "idx_note_updatedAt", columnList = "updatedAt"),
        @Index(name = "idx_note_folderId", columnList = "folderId"),
        @Index(name = "idx_note_dayDate", columnList = "dayDate"),
})
public class NotebookNote {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String folderId;

    public String title;

    @Column(nullable = false, length = 1000000)
    public String contentHtml = "";

    @Column(nullable = false, length = 200000)
    public String plain = "";

    @Column(nullable = false)
    public String kind = "note";

    @Column(nullable = false)
    public boolean isFavorite = false;

    @Column(nullable = false)
    public boolean isTemplate = false;

    public String tradeId;

    public String dayDate;

    @Column(nullable = false, length = 200000)
    public String sessionLog = "[]";

    @Column(nullable = false)
    public Instant createdAt = Instant.now();

    @Column(nullable = false)
    public Instant updatedAt = Instant.now();
}
