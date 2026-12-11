package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.Execution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExecutionRepo extends JpaRepository<Execution, String> {
    List<Execution> findByTradeIdOrderByTimeAsc(String tradeId);

    void deleteByTradeId(String tradeId);

    List<Execution> findByDedupeHashIsNotNull();

    long countByDedupeHash(String hash);
}
