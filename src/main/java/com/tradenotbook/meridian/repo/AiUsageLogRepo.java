package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.AiUsageLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface AiUsageLogRepo extends JpaRepository<AiUsageLog, String> {
    List<AiUsageLog> findByCreatedAtGreaterThanEqual(Instant since);

    long countByRouteAndCachedFalseAndCreatedAtGreaterThanEqual(String route, Instant since);
}
