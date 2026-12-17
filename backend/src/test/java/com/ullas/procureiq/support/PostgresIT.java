package com.ullas.procureiq.support;

import com.ullas.procureiq.policy.EmbeddingClient;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
 *
 * <p>Policy search is on, with a word-hashing embedder instead of Ollama and ingestion that finishes
 * before the first test runs.
 */
@SpringBootTest(properties = {"procureiq.rag.ingest=blocking", "procureiq.rag.min-similarity=0.2"})
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@Testcontainers(disabledWithoutDocker = true)
@Import(PostgresIT.FakeEmbeddings.class)
public abstract class PostgresIT {

    @TestConfiguration
    static class FakeEmbeddings {
        @Bean
        @Primary
        EmbeddingClient hashingEmbeddingClient() {
            return new HashingEmbeddingClient();
        }
    }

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
