package com.firebreak.catalog.api;

import java.util.List;
import java.util.UUID;

public record ImportResult(
        UUID importId,
        boolean dryRun,
        List<ImportChange> changes,
        List<ImportError> errors,
        List<ImportWarning> warnings,
        Counts counts) {

    public record Counts(int created, int updated, int archived, int unchanged) {
    }

    public ImportResult {
        changes = List.copyOf(changes);
        errors = List.copyOf(errors);
        warnings = List.copyOf(warnings);
    }
}
