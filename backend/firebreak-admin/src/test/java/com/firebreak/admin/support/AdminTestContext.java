package com.firebreak.admin.support;

import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real admin beans (component scan) over an in-process H2 database in PostgreSQL mode, with fakes for every SPI
 * and a movable clock. Used by tests that exercise the wiring end to end, including the web layer.
 */
@Configuration
@EnableTransactionManagement
@EnableWebMvc
@ComponentScan(basePackages = "com.firebreak.admin.internal")
public class AdminTestContext {

    public static final Instant START = Instant.parse("2026-12-03T10:00:00Z");

    @Bean
    DataSource dataSource() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:admin-ctx-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000",
                "sa", "");
        Flyway.configure().dataSource(ds).locations(DatabaseIT.MIGRATIONS).load().migrate();
        return ds;
    }

    @Bean
    JdbcClient jdbcClient(DataSource ds) {
        return JdbcClient.create(ds);
    }

    @Bean
    PlatformTransactionManager transactionManager(DataSource ds) {
        return new DataSourceTransactionManager(ds);
    }

    @Bean
    TransactionOperations transactionOperations(PlatformTransactionManager tm) {
        return new TransactionTemplate(tm);
    }

    @Bean
    MutableClock clock() {
        return new MutableClock(START);
    }

    @Bean
    JsonMapper jsonMapper() {
        return JsonMapper.builder().build();
    }

    @Bean
    FakeAuthEmailSender fakeEmails() {
        return new FakeAuthEmailSender();
    }

    @Bean
    FakeBillingProvider fakeBilling() {
        return new FakeBillingProvider();
    }

    @Bean
    FakeAdminNotifier fakeNotifier() {
        return new FakeAdminNotifier();
    }

    @Bean
    FakeAuditVisibilityFilter fakeVisibility() {
        return new FakeAuditVisibilityFilter();
    }

    @Bean
    CapturedEvents capturedEvents() {
        return new CapturedEvents();
    }
}
