package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.TradeTag;
import com.tradenotbook.meridian.domain.TradeTag.TradeTagId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TradeTagRepo extends JpaRepository<TradeTag, TradeTagId> {
    List<TradeTag> findByTradeId(String tradeId);

    List<TradeTag> findByTradeIdIn(List<String> tradeIds);

    void deleteByTradeId(String tradeId);

    long deleteByTradeIdInAndTagId(List<String> tradeIds, String tagId);
}
