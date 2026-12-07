package com.firebreak.app.config;

import org.springframework.boot.actuate.endpoint.SecurityContext;
import org.springframework.boot.health.actuate.endpoint.AdditionalHealthEndpointPath;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroup;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroupsPostProcessor;
import org.springframework.boot.health.actuate.endpoint.HttpCodeStatusMapper;
import org.springframework.boot.health.actuate.endpoint.StatusAggregator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Keeps third-party connectors out of the app's own health (NFR-02, NFR-12).
 *
 * <p>Contract with {@code integrations}: a connector reports through a {@code HealthIndicator} named
 * {@code connector-<name>} (for example a bean {@code connector-slackHealthIndicator}). Such indicators are removed from
 * the aggregate {@code /actuator/health}, so a connector that is down never turns the app DOWN, and they are served,
 * with their real status, by the {@code connectors} group ({@code /actuator/health/connectors}). Liveness and readiness
 * list only the app's own state and database, so they ignore connectors too. Startup never needs a connector.
 */
@Configuration(proxyBeanMethods = false)
public class ConnectorHealthConfig {

    public static final String CONNECTOR_PREFIX = "connector-";
    public static final String CONNECTORS_GROUP = "connectors";

    @Bean
    static HealthEndpointGroupsPostProcessor connectorsStayOutOfAggregateHealth() {
        return groups -> new HealthEndpointGroups() {
            @Override
            public HealthEndpointGroup getPrimary() {
                return withoutConnectors(groups.getPrimary());
            }

            @Override
            public java.util.Set<String> getNames() {
                return groups.getNames();
            }

            @Override
            public HealthEndpointGroup get(String name) {
                HealthEndpointGroup group = groups.get(name);
                return CONNECTORS_GROUP.equals(name) && group != null ? onlyConnectors(group) : group;
            }

            @Override
            public HealthEndpointGroup get(AdditionalHealthEndpointPath path) {
                return groups.get(path);
            }
        };
    }

    /** Boot group membership has no wildcards, so the {@code connectors} group is narrowed to the prefix here. */
    static HealthEndpointGroup onlyConnectors(HealthEndpointGroup delegate) {
        return new Delegating(delegate) {
            @Override
            public boolean isMember(String name) {
                return name.startsWith(CONNECTOR_PREFIX) && delegate.isMember(name);
            }
        };
    }

    static HealthEndpointGroup withoutConnectors(HealthEndpointGroup delegate) {
        return new Delegating(delegate) {
            @Override
            public boolean isMember(String name) {
                return !name.startsWith(CONNECTOR_PREFIX) && delegate.isMember(name);
            }
        };
    }

    private abstract static class Delegating implements HealthEndpointGroup {

        private final HealthEndpointGroup delegate;

        Delegating(HealthEndpointGroup delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean showComponents(SecurityContext securityContext) {
            return delegate.showComponents(securityContext);
        }

        @Override
        public boolean showDetails(SecurityContext securityContext) {
            return delegate.showDetails(securityContext);
        }

        @Override
        public StatusAggregator getStatusAggregator() {
            return delegate.getStatusAggregator();
        }

        @Override
        public HttpCodeStatusMapper getHttpCodeStatusMapper() {
            return delegate.getHttpCodeStatusMapper();
        }

        @Override
        public AdditionalHealthEndpointPath getAdditionalPath() {
            return delegate.getAdditionalPath();
        }
    }
}
