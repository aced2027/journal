package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.TradeAttachment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TradeAttachmentRepo extends JpaRepository<TradeAttachment, String> {
    List<TradeAttachment> findByTradeIdOrderByCreatedAtAsc(String tradeId);

    void deleteByTradeId(String tradeId);
}
