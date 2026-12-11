package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.PlaybookRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlaybookRuleRepo extends JpaRepository<PlaybookRule, String> {
    List<PlaybookRule> findByPlaybookIdOrderBySortOrderAsc(String playbookId);

    void deleteByPlaybookId(String playbookId);
}
