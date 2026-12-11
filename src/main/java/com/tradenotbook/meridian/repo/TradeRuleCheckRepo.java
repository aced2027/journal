package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.TradeRuleCheck;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TradeRuleCheckRepo extends JpaRepository<TradeRuleCheck, String> {
    List<TradeRuleCheck> findByTradeId(String tradeId);

    void deleteByTradeId(String tradeId);
}
