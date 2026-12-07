package com.firebreak.app.stream;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import com.firebreak.incident.api.IncidentAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Chooses the {@link PushBroker} ({@code firebreak.stream.broker}) and the safe default for incident visibility. */
@Configuration(proxyBeanMethods = false)
public class StreamConfig {

    @Bean
    @ConditionalOnProperty(name = "firebreak.stream.broker", havingValue = "in-memory")
    PushBroker inMemoryPushBroker() {
        return new InMemoryPushBroker();
    }

    /**
     * Multi-node fan-out (K1). The LISTEN connection is opened by the broker itself from the same datasource settings, so
     * it is not taken from the pool and the application starts even if the database is briefly unreachable.
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    @ConditionalOnProperty(name = "firebreak.stream.broker", havingValue = "postgres", matchIfMissing = true)
    PostgresPushBroker postgresPushBroker(JdbcClient jdbc, MeterRegistry meters,
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username:}") String user,
            @Value("${spring.datasource.password:}") String password) {
        return new PostgresPushBroker(jdbc, meters, url, user, password);
    }

    /**
     * What decides who sees an incident message: the incident module access rules. Without that module the answer is the
     * fail-closed default that denies every incident (never leak a restricted incident through the stream, FR-DEC-07).
     */
    @Bean
    IncidentVisibility incidentVisibility(ObjectProvider<IncidentAccess> access) {
        IncidentAccess incidentAccess = access.getIfAvailable();
        return incidentAccess == null ? new DenyAllIncidentVisibility() : new IncidentAccessVisibility(incidentAccess);
    }
}
