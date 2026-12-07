package com.firebreak.incident.api;

import java.util.List;

/** A severity definition (FR-DEC-03); rank 1 is the most severe. */
public record SeverityView(SeverityId id, String key, String name, int rank, String definition, List<String> examples,
        boolean pirRequired, boolean active) {

    public SeverityView {
        examples = examples == null ? List.of() : List.copyOf(examples);
    }
}
