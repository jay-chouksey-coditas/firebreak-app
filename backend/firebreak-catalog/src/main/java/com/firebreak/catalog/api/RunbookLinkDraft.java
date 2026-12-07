package com.firebreak.catalog.api;

import java.util.List;

/** A runbook link to store. A non-null {@code id} that belongs to the service keeps that link's id. */
public record RunbookLinkDraft(RunbookLinkId id, String title, String url, List<String> steps) {

    public RunbookLinkDraft {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
