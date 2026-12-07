package com.firebreak.catalog.api;

/** An alert matches a service when it has a label with exactly this key and value (case-sensitive, decision D4). */
public record AlertMatchRule(String labelKey, String labelValue) {
}
