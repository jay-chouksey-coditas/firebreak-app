package com.firebreak.catalog.support;

import java.time.Clock;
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
 * The real catalog beans (component scan of internal) over in-process H2 with the catalog migrations applied, with
 * fakes for the admin ports (the stubs of test.md 1.5). Replaces a full application context: catalog has no main
 * class of its own.
 */
@Configuration
@EnableTransactionManagement
@EnableWebMvc
@ComponentScan(basePackages = "com.firebreak.catalog.internal")
public class CatalogTestContext {

    @Bean
    DataSource dataSource() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:catalog-ctx-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000",
                "sa", "");
        Flyway.configure().dataSource(ds).locations(CatalogFixture.MIGRATIONS).load().migrate();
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
    Clock clock() {
        return new MutableClock(CatalogFixture.T0);
    }

    @Bean
    JsonMapper jsonMapper() {
        return JsonMapper.builder().build();
    }

    @Bean
    FakeAccessPolicy accessPolicy() {
        return new FakeAccessPolicy();
    }

    @Bean
    FakeDirectory directory() {
        return new FakeDirectory();
    }
}
