package com.firebreak.catalog.api;

/** A problem that stops an import. {@code index} is the 0-based position of the item in the file. */
public record ImportError(int index, String key, String field, String message) {
}
