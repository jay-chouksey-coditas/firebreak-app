package com.firebreak.incident.api;

/** Where an alert came from (specs 3.5). Phase gating belongs to integrations. */
public enum AlertSource {
    GENERIC_WEBHOOK, GRAFANA, ALERTMANAGER, CLOUDWATCH, DATADOG, NEW_RELIC
}
