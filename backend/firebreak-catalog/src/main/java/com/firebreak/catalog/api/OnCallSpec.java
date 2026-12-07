package com.firebreak.catalog.api;

/** The {@code onCall} block of an import file. */
public record OnCallSpec(String tool, String serviceId, String escalationPolicyId) {
}
