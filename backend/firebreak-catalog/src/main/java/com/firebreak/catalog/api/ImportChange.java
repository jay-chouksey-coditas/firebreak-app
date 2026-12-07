package com.firebreak.catalog.api;

import java.util.List;

public record ImportChange(String key, Kind kind, List<String> changedFields) {

    public enum Kind { CREATE, UPDATE, ARCHIVE, UNCHANGED }

    public ImportChange {
        changedFields = List.copyOf(changedFields);
    }
}
