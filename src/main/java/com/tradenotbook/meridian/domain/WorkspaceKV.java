package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** JPA port of the Prisma `WorkspaceKV` model (settings + import batch bookkeeping). */
@Entity
@Table(name = "WorkspaceKV")
public class WorkspaceKV {

    @Id
    public String key;

    @Column(nullable = false, length = 4000000)
    public String value;
}
