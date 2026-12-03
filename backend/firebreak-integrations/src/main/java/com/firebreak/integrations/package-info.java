/**
 * Integrations module. Owns: Connectors to Slack, PagerDuty/Opsgenie/Grafana OnCall, Jira, alert webhooks and video (section 6).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Integrations")
package com.firebreak.integrations;

import org.springframework.modulith.ApplicationModule;