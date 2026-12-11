package com.tradenotbook.meridian.layers;

import com.tradenotbook.meridian.domain.BackupRecord;
import com.tradenotbook.meridian.repo.BackupRecordRepo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * LAYER 13 — Availability & Recovery (port of src/lib/layers/backup.ts).
 *
 * SQLite backup via `VACUUM INTO`, which produces a consistent snapshot
 * even while the database is in use (unlike a raw file copy with WAL).
 * Every backup is recorded in the BackupRecord table so the console can
 * verify recency.
 */
@Service
public class BackupService {

    private final DataSource dataSource;
    private final BackupRecordRepo repo;
    private final Path backupDir;

    public BackupService(DataSource dataSource, BackupRecordRepo repo,
                         @Value("${spring.datasource.url}") String jdbcUrl) {
        this.dataSource = dataSource;
        this.repo = repo;
        this.backupDir = Paths.get(dbFilePath(jdbcUrl)).getParent().resolve("backups").toAbsolutePath();
    }

    /** Extract "db/tradenotbook.db" from "jdbc:sqlite:db/tradenotbook.db?params". */
    static String dbFilePath(String jdbcUrl) {
        String s = jdbcUrl.substring("jdbc:sqlite:".length());
        int q = s.indexOf('?');
        return q >= 0 ? s.substring(0, q) : s;
    }

    public record BackupResult(BackupRecord record, Path path) {
    }

    public BackupResult createBackup(String kind) throws IOException {
        Files.createDirectories(backupDir);
        String stamp = Instant.now().toString().replace(":", "-").replace(".", "-");
        String filename = "tnb-backup-" + stamp + ".db";
        Path target = backupDir.resolve(filename);
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("VACUUM INTO '" + target.toString().replace("'", "''") + "'");
        } catch (Exception e) {
            throw new IOException("VACUUM INTO failed: " + e.getMessage(), e);
        }
        BackupRecord record = new BackupRecord();
        record.filename = filename;
        record.sizeBytes = (int) Files.size(target);
        record.kind = kind;
        record.createdAt = Instant.now();
        record = repo.save(record);
        return new BackupResult(record, target);
    }

    public List<BackupRecord> listBackups() {
        return repo.findTop25ByOrderByCreatedAtDesc();
    }

    public Path backupFilePath(String filename) {
        Path safe = backupDir.resolve(Paths.get(filename).getFileName());
        return Files.exists(safe) ? safe : null;
    }

    /** Prune: keep the newest N backup files on disk to avoid unbounded growth. */
    public void pruneBackups(int keep) {
        try (Stream<Path> files = Files.list(backupDir)) {
            List<Path> backups = new ArrayList<>(files
                    .filter(p -> p.getFileName().toString().startsWith("tnb-backup-")
                            && p.getFileName().toString().endsWith(".db"))
                    .sorted(Comparator.comparingLong(p -> -lastModified(p)))
                    .toList());
            for (int i = keep; i < backups.size(); i++) {
                try {
                    Files.deleteIfExists(backups.get(i));
                } catch (IOException ignored) {
                    /* best effort */
                }
            }
        } catch (IOException ignored) {
            /* best effort */
        }
    }

    private static long lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }
}
