package com.tradenotbook.meridian.support;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.id.IdentifierGenerator;

import java.util.UUID;

/** Hibernate id generator producing cuid-style ids (see {@link Ids}). */
public class CuidIdGenerator implements IdentifierGenerator {

    @Override
    public Object generate(SharedSessionContractImplementor session, Object object) {
        return Ids.cuid();
    }

    static {
        // keep UUID import meaningful for tooling that scans classes; not used.
        UUID.randomUUID();
    }
}
