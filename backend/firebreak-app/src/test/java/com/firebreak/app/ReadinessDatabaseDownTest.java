package com.firebreak.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;

/** TC-APP-HLT-010: with the database gone readiness is DOWN (503) so the node leaves rotation; liveness stays UP. */
@DirtiesContext
class ReadinessDatabaseDownTest extends AppIntegrationTest {

    @Autowired
    DataSource dataSource;

    @Test
    void readinessGoesDownWhenTheDatabaseIsUnreachable() throws Exception {
        assertThat(get("/actuator/health/readiness").status()).isEqualTo(200);

        ((HikariDataSource) dataSource).close(); // every connection attempt now fails

        Resp readiness = get("/actuator/health/readiness");
        assertThat(readiness.status()).isEqualTo(503);
        assertThat(readiness.body()).contains("\"status\":\"DOWN\"");
        assertThat(get("/actuator/health/liveness").status()).isEqualTo(200);
    }
}
