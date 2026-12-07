package com.firebreak.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.support.DatabaseIT;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class FlywayMigrationIT extends DatabaseIT {

    @Test
    void migrationsApplyOnAnEmptyDatabase() {
        Integer tables = jdbc.sql("select count(*) from information_schema.tables where table_name = 'admin_schema_marker'")
                .query(Integer.class).single();
        assertThat(tables).isEqualTo(1);
    }

    @Test
    void migrationsAreIdempotentOnRerun() {
        var result = Flyway.configure().dataSource(dataSource).locations(MIGRATIONS).load().migrate();
        assertThat(result.migrationsExecuted).isZero();
    }

    @Test
    void everyMigrationIsValid() {
        Flyway.configure().dataSource(dataSource).locations(MIGRATIONS).load().validate();
    }
}
