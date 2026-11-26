package com.appfuxion.notify.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base class for integration tests. Uses the database named by TEST_DB_URL when set (fast local runs),
 * otherwise starts a throw-away PostgreSQL container with Testcontainers.
 */
@SpringBootTest(properties = {"notify.dev-seed=false", "spring.datasource.hikari.maximum-pool-size=6", "spring.datasource.hikari.minimum-idle=1", "spring.main.banner-mode=off",
        "notify.scheduling.enabled=false", "notify.broker.inmemory.auto-deliver=false",
        "notify.provider.mode=in-process", "notify.provider.failure-rate=0", "notify.provider.latency-min-ms=0",
        "notify.provider.latency-max-ms=0", "notify.provider.rate-limit-per-minute=1000000"})
public abstract class PostgresIntegrationTest {

    private static PostgreSQLContainer<?> container;
    private static final Path UPLOAD_DIR = createUploadDir();

    @Autowired
    protected JdbcTemplate jdbc;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        String url = System.getenv("TEST_DB_URL");
        if (url != null && !url.isBlank()) {
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.username", () -> env("TEST_DB_USER", "postgres"));
            registry.add("spring.datasource.password", () -> env("TEST_DB_PASSWORD", "postgres"));
        } else {
            synchronized (PostgresIntegrationTest.class) {
                if (container == null) {
                    container = new PostgreSQLContainer<>("postgres:16");
                    container.start();
                }
            }
            registry.add("spring.datasource.url", container::getJdbcUrl);
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
        }
        registry.add("notify.upload-dir", () -> UPLOAD_DIR.toString());
    }

    @BeforeEach
    void cleanDatabase() {
        List<String> tables = jdbc.queryForList(
                "select tablename from pg_tables where schemaname = 'public' and tablename <> 'flyway_schema_history'",
                String.class);
        if (!tables.isEmpty()) {
            jdbc.execute("truncate table " + String.join(", ", tables) + " restart identity cascade");
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static Path createUploadDir() {
        try {
            return Files.createTempDirectory("notify-uploads");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
