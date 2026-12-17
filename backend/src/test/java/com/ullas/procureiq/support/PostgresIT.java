package com.ullas.procureiq.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Base for tests that need real Postgres with pgvector (the image docker-compose uses).
 *
 * <p>One container is shared by every subclass, so Spring can cache one context for all of them. It
 * starts lazily from the property source, which only runs when a test actually executes: with no
 * Docker, {@code disabledWithoutDocker} skips these classes and {@code ./mvnw test} still passes.
 */
@SpringBootTest
@ActiveProfiles("postgres")
@Testcontainers(disabledWithoutDocker = true)
public abstract class PostgresIT {

    private static final DockerImageName PGVECTOR =
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> postgres;

    private static synchronized PostgreSQLContainer<?> postgres() {
        if (postgres == null) {
            postgres = new PostgreSQLContainer<>(PGVECTOR);
            postgres.start(); // stopped by Testcontainers' reaper when the JVM exits
        }
        return postgres;
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres().getJdbcUrl());
        registry.add("spring.datasource.username", () -> postgres().getUsername());
        registry.add("spring.datasource.password", () -> postgres().getPassword());
    }
}
