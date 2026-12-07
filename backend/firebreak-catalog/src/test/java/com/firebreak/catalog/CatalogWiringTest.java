package com.firebreak.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.catalog.api.CatalogAdmin;
import com.firebreak.catalog.api.ResponderSuggestions;
import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.support.CatalogTestContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;

/** The catalog beans start together over a database with the catalog migrations applied (CAT-T01). */
@SpringJUnitConfig(CatalogTestContext.class)
@WebAppConfiguration
class CatalogWiringTest {

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcClient jdbc;

    @Test
    void publicInterfacesAreBeans() {
        assertThat(context.getBean(CatalogAdmin.class)).isNotNull();
        assertThat(context.getBean(ServiceCatalog.class)).isNotNull();
        assertThat(context.getBean(ResponderSuggestions.class)).isNotNull();
    }

    @Test
    void catalogMigrationsAreApplied() {
        long applied = jdbc.sql("select count(*) from flyway_schema_history where success = true").query(Long.class).single();
        assertThat(applied).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.sql("select count(*) from catalog_service").query(Long.class).single()).isZero();
    }
}
