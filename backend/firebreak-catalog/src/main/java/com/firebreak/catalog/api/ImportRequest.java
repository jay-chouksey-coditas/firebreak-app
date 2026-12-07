package com.firebreak.catalog.api;

import java.util.List;

public record ImportRequest(List<ServiceSpec> services, boolean dryRun, boolean prune) {

    public ImportRequest {
        services = services == null ? List.of() : List.copyOf(services);
    }
}
