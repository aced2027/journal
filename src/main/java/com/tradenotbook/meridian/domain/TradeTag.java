package com.tradenotbook.meridian.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;

/** JPA port of the Prisma `TradeTag` join model (composite primary key). */
@Entity
@Table(name = "TradeTag")
@IdClass(TradeTag.TradeTagId.class)
public class TradeTag {

    @Id
    public String tradeId;

    @Id
    public String tagId;

    public TradeTag() {
    }

    public TradeTag(String tradeId, String tagId) {
        this.tradeId = tradeId;
        this.tagId = tagId;
    }

    public static class TradeTagId implements Serializable {
        public String tradeId;
        public String tagId;

        public TradeTagId() {
        }

        public TradeTagId(String tradeId, String tagId) {
            this.tradeId = tradeId;
            this.tagId = tagId;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof TradeTagId other)) return false;
            return java.util.Objects.equals(tradeId, other.tradeId) && java.util.Objects.equals(tagId, other.tagId);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(tradeId, tagId);
        }
    }
}
