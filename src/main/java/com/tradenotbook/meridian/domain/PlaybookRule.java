package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** JPA port of the Prisma `PlaybookRule` model. */
@Entity
@Table(name = "PlaybookRule")
public class PlaybookRule {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    @Column(nullable = false)
    public String playbookId;

    @Column(nullable = false)
    public String category;

    @Column(nullable = false)
    public String text;

    @Column(nullable = false)
    public int sortOrder = 0;
}
