package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** JPA port of the Prisma `ImportTemplate` model (saved CSV column mappings). */
@Entity
@Table(name = "ImportTemplate")
public class ImportTemplate {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String name;

    @Column(nullable = false)
    public String broker = "";

    @Column(nullable = false, length = 10000)
    public String mapping = "{}";

    @Column(nullable = false)
    public Instant createdAt = Instant.now();
}
