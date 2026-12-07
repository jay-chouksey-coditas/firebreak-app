package com.firebreak.admin.support;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Base for admin database tests. Gives every test a fresh in-process H2 database in PostgreSQL mode with the admin
 * migrations applied, so no server or Docker is needed. Because production runs PostgreSQL, migrations must be
 * portable SQL; anything H2 cannot run (partial indexes, advisory locks) needs a portable design instead.
 */
public abstract class DatabaseIT {

    public static final String MIGRATIONS = "classpath:db/migration/admin";

    protected DataSource dataSource;
    protected JdbcClient jdbc;

    @BeforeEach
    void freshDatabase() {
        // A unique name per test keeps tests isolated and safe to run in parallel.
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:admin-" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
                        + ";LOCK_TIMEOUT=30000",
                "sa", "");
        this.dataSource = ds;
        migrate(ds);
        this.jdbc = JdbcClient.create(ds);
    }

    protected static void migrate(DataSource ds) {
        Flyway.configure().dataSource(ds).locations(MIGRATIONS).load().migrate();
    }
}
