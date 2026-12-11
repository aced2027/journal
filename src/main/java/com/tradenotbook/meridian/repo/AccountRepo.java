package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.Account;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AccountRepo extends JpaRepository<Account, String> {
    List<Account> findAllByOrderByCreatedAtAsc();

    Optional<Account> findFirstByName(String name);
}
