package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** JPA port of the Prisma `TradeRuleCheck` model (playbook adherence per trade). */
@Entity
@Table(name = "TradeRuleCheck")
public class TradeRuleCheck {

    @Id
    @GeneratedValue(generator = "cuid")
    @org.hibernate.annotations.GenericGenerator(name = "cuid", strategy = "com.tradenotbook.meridian.support.CuidIdGenerator")
    public String id;

    public String tradeId;

    public String ruleId;

    @Column(nullable = false)
    public boolean passed = true;
}
