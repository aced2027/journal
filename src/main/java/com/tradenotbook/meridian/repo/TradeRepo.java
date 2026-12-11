package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.Trade;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TradeRepo extends JpaRepository<Trade, String> {
    List<Trade> findAllByOrderByEntryTimeDesc();

    List<Trade> findAllByOrderByEntryTimeAsc();

    List<Trade> findByEntryTimeGreaterThanEqualOrderByEntryTimeAsc(java.time.Instant since);

    long countByAccountId(String accountId);

    void deleteByAccountId(String accountId);
}
