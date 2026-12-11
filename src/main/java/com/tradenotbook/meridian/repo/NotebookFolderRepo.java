package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.NotebookFolder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NotebookFolderRepo extends JpaRepository<NotebookFolder, String> {
    List<NotebookFolder> findAllByOrderBySortOrderAsc();

    Optional<NotebookFolder> findFirstByName(String name);
}
