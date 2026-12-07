package com.firebreak.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.FirebreakApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.core.ApplicationModules;

/** TC-APP-BOOT-001, 002, 011, 021: the assembly starts, migrates once, and refuses to start on a bad migration. */
class ApplicationBootTest extends AppIntegrationTest {

    private static final String H2 = ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";
    private static final String LOCATIONS = "classpath:db/migration/admin,classpath:db/migration/catalog";

    @Autowired
    JdbcClient jdbc;

    @Value("${firebreak.region}")
    String region;

    @Test
    void contextLoadsWithAllModules() {
        assertThat(ApplicationModules.of(FirebreakApplication.class).stream().count()).isGreaterThanOrEqualTo(12);
        assertThat(region).isEqualTo("default");
    }

    @Test
    void flywayAppliedEveryModulesMigrationsWithoutFailures() {
        long failed = jdbc.sql("select count(*) from flyway_schema_history where success = false").query(Long.class).single();
        long applied = jdbc.sql("select count(*) from flyway_schema_history where version is not null").query(Long.class).single();
        assertThat(failed).isZero();
        assertThat(applied).isGreaterThanOrEqualTo(10); // admin V1..V9 and catalog V100
    }

    /** A second application, started like production: settings go in as command-line arguments, which win over files. */
    private static Node node(String db, String locations) {
        return new Node(new SpringApplicationBuilder(FirebreakApplication.class).web(WebApplicationType.SERVLET),
                new String[] {"--server.port=0", "--spring.main.banner-mode=off", "--firebreak.stream.broker=in-memory",
                        "--spring.datasource.url=jdbc:h2:mem:" + db + H2, "--spring.datasource.username=sa",
                        "--spring.datasource.password=", "--spring.flyway.locations=" + locations});
    }

    private record Node(SpringApplicationBuilder builder, String[] args) {
        ConfigurableApplicationContext run() {
            return builder.run(args);
        }
    }

    @Test
    void failedMigrationStopsStartup() {
        var app = node("boot-bad-migration", LOCATIONS + ",classpath:db/bad-migration");

        assertThatThrownBy(() -> app.run().close()).hasStackTraceContaining("V999");
    }

    @Test
    void twoNodesShareMigrationsExactlyOnce() throws Exception {
        CompletableFuture<ConfigurableApplicationContext> a = CompletableFuture.supplyAsync(() -> node("boot-two-nodes", LOCATIONS).run());
        CompletableFuture<ConfigurableApplicationContext> b = CompletableFuture.supplyAsync(() -> node("boot-two-nodes", LOCATIONS).run());
        try (ConfigurableApplicationContext ca = a.get(); ConfigurableApplicationContext cb = b.get()) {
            JdbcClient db = ca.getBean(JdbcClient.class);
            List<Integer> counts = db.sql("select count(*) from flyway_schema_history where version is not null group by version")
                    .query(Integer.class).list();
            assertThat(counts).isNotEmpty().allMatch(c -> c == 1);
            for (ConfigurableApplicationContext ctx : List.of(ca, cb)) {
                String port = ctx.getEnvironment().getProperty("local.server.port");
                HttpResponse<String> r = HttpClient.newHttpClient().send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health/readiness")).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(r.statusCode()).isEqualTo(200);
            }
        }
    }
}
