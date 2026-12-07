package com.firebreak.catalog.api;

import com.firebreak.common.TeamId;

/**
 * Search filters. A null {@code status} means ACTIVE only. {@code text} matches name or key, case-insensitively and
 * literally. Size is 1..200.
 */
public record ServiceQuery(String text, TeamId teamId, Tier tier, ServiceStatus status, int page, int size) {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;

    /** First page of ACTIVE services, default size. */
    public static ServiceQuery firstPage() {
        return new ServiceQuery(null, null, null, null, 0, DEFAULT_SIZE);
    }

    public ServiceQuery withPage(int newPage, int newSize) {
        return new ServiceQuery(text, teamId, tier, status, newPage, newSize);
    }
}
