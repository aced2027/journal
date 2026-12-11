package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.Playbook;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PlaybookRepo extends JpaRepository<Playbook, String> {
    List<Playbook> findAllByOrderByCreatedAtAsc();

    Optional<Playbook> findFirstByName(String name);
}
