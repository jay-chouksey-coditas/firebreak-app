package com.firebreak.catalog.api;

import com.firebreak.common.ValidationException;

/** Thrown by a real (non dry-run) import with errors: nothing was applied. Carries the full result. */
public class ImportFailedException extends ValidationException {

    public static final String CODE = "CATALOG_IMPORT_INVALID";

    private final transient ImportResult result;

    public ImportFailedException(ImportResult result) {
        super(CODE, "Import has " + result.errors().size() + " error(s); nothing was applied",
                result.errors().stream()
                        .map(e -> "#" + e.index() + " " + e.key() + " " + e.field() + ": " + e.message())
                        .limit(50).toList(),
                null);
        this.result = result;
    }

    public ImportResult result() {
        return result;
    }
}
