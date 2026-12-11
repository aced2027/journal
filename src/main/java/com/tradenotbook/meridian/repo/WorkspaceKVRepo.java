package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.WorkspaceKV;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WorkspaceKVRepo extends JpaRepository<WorkspaceKV, String> {
    Optional<WorkspaceKV> findFirstByKeyStartsWith(String prefix);

    List<WorkspaceKV> findByKeyStartsWith(String prefix);
}
