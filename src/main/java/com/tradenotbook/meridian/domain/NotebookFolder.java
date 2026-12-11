package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** JPA port of the Prisma `NotebookFolder` model. */
@Entity
@Table(name = "NotebookFolder")
public class NotebookFolder {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String name;

    @Column(nullable = false)
    public String icon = "Folder";

    @Column(nullable = false)
    public int sortOrder = 0;

    @Column(nullable = false)
    public boolean isSystem = false;
}
