package com.ullas.procureiq.config;

import com.ullas.procureiq.repo.SupplierRepository;
import com.ullas.procureiq.support.PostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/** The context only starts if Flyway applied every migration and Hibernate's validate found the entities match. */
class MigrationsIT extends PostgresIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SupplierRepository suppliers;

    @Test
    void flywayAppliedAllMigrations() {
        var versions = jdbc.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")
                .query(String.class).list();
        assertThat(versions).startsWith("1", "2");
    }

    @Test
    void pgvectorAndPolicyTablesExist() {
        assertThat(jdbc.sql("SELECT count(*) FROM pg_extension WHERE extname = 'vector'").query(Long.class).single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM information_schema.tables WHERE table_name IN ('policy_document', 'policy_chunk')")
                .query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void seededSuppliersLiveInTheMigratedSchema() {
        assertThat(suppliers.count()).isEqualTo(12);
    }
}
