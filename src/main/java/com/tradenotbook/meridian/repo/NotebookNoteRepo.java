package com.tradenotbook.meridian.repo;

import com.tradenotbook.meridian.domain.NotebookNote;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotebookNoteRepo extends JpaRepository<NotebookNote, String> {
    List<NotebookNote> findAllByOrderByUpdatedAtDesc();

    Optional<NotebookNote> findFirstByKindAndDayDateAndIdNot(String kind, String dayDate, String id);

    List<NotebookNote> findByDayDateIn(List<String> dayDates);

    List<NotebookNote> findByUpdatedAtGreaterThanEqual(Instant since);
}
