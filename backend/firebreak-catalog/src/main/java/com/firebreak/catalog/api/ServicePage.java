package com.firebreak.catalog.api;

import java.util.List;

public record ServicePage(List<ServiceSummary> items, long total, int page, int size) {

    public ServicePage {
        items = List.copyOf(items);
    }
}
