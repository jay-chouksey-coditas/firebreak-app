package com.firebreak.incident.api;

import java.util.List;

/**
 * Create or update a severity. On create {@code key} and {@code name} are required, {@code rank} defaults to the
 * next free one and {@code pirRequired} to false. On update key and rank are ignored (rank changes through reorder).
 */
public record SaveSeverity(String key, String name, Integer rank, String definition, List<String> examples, Boolean pirRequired) {
}
