package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.ImportTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ImportTemplateRepo extends JpaRepository<ImportTemplate, String> {
    List<ImportTemplate> findAllByOrderByCreatedAtDesc();

    Optional<ImportTemplate> findFirstByName(String name);
}
