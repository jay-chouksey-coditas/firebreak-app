package com.firebreak.people.api;

/** Where an on-call answer came from. */
public enum OnCallSource {
    PAGERDUTY, OPSGENIE, GRAFANA_ONCALL, OWNING_TEAM_FALLBACK
}
