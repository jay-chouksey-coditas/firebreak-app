package com.firebreak.catalog.api;

import java.util.List;

/** A runbook entry of an import file. {@code steps} is accepted by the parser but rejected until v1. */
public record RunbookSpec(String title, String url, List<String> steps) {

    public RunbookSpec {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
