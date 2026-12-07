package com.firebreak.catalog.api;

/**
 * The on-call tool reference and escalation path of a service. {@code escalationPolicyId} is optional; when empty the
 * default of the tool for that service is used.
 */
public record OnCallReference(OnCallTool tool, String externalServiceId, String escalationPolicyId) {
}
