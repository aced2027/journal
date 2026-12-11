package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.BackupRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BackupRecordRepo extends JpaRepository<BackupRecord, String> {
    List<BackupRecord> findTop25ByOrderByCreatedAtDesc();
}
