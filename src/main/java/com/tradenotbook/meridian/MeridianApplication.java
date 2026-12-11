package com.tradenotbook.meridian;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * TradeNotBook (Meridian Desk) — trading journal application entry point.
 *
 * Java / Spring Boot port of the original Next.js full-stack app: the
 * REST API lives in {@code api}, the production framework port
 * (rate limiting, structured logs, metrics, caching, backups) in
 * {@code layers}, business logic in {@code svc}, and the React SPA is
 * served from {@code src/main/resources/static}.
 */
@SpringBootApplication
public class MeridianApplication {

    public static void main(String[] args) throws Exception {
        ensureDatabaseDirectory();
        SpringApplication.run(MeridianApplication.class, args);
    }

    /**
     * SQLite cannot create missing parent directories, so make sure the
     * directory holding the database file (from spring.datasource.url in
     * application.properties) exists before the DataSource boots.
     */
    private static void ensureDatabaseDirectory() throws Exception {
        Properties props = new Properties();
        try (InputStream in = MeridianApplication.class.getResourceAsStream("/application.properties")) {
            if (in != null) props.load(in);
        }
        String url = props.getProperty("spring.datasource.url", "jdbc:sqlite:db/tradenotbook.db");
        if (!url.startsWith("jdbc:sqlite:")) return;
        String file = url.substring("jdbc:sqlite:".length());
        int q = file.indexOf('?');
        if (q >= 0) file = file.substring(0, q);
        if (file.isBlank() || file.equals(":memory:")) return;
        Path parent = Path.of(file).toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }
}
