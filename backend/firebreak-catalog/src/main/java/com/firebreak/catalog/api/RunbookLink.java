package com.firebreak.catalog.api;

import java.util.List;

/** A runbook link of a service, as stored. {@code steps} is always empty until v1 (FR-ACT-07). */
public record RunbookLink(RunbookLinkId id, String title, String url, int position, List<String> steps) {

    public RunbookLink {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
