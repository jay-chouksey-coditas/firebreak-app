package com.firebreak.catalog.internal.imports;

import com.firebreak.common.ValidationException;
import java.util.List;

/**
 * The import body could not be read: too large (413), wrong media type or charset (415), or malformed / not matching
 * the schema (422). The message is safe to show: no class names, no stack, no echo of document content.
 */
public class ImportParseException extends ValidationException {

    public static final String CODE = "CATALOG_IMPORT_UNREADABLE";

    public enum Kind { TOO_LARGE, UNSUPPORTED_MEDIA_TYPE, INVALID }

    private final Kind kind;

    public ImportParseException(Kind kind, String message) {
        super(CODE, message, List.of(), null);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
