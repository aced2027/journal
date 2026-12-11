package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.Tag;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TagRepo extends JpaRepository<Tag, String> {
    List<Tag> findAllByOrderByNameAsc();

    Optional<Tag> findByName(String name);
}
