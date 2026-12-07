package com.firebreak.catalog.api;

import com.firebreak.common.ServiceId;
import java.util.List;

/** The alert match rules of one ACTIVE service, for {@code integrations} (decision D4). */
public record ServiceAlertMatchRules(ServiceId serviceId, List<AlertMatchRule> rules) {

    public ServiceAlertMatchRules {
        rules = List.copyOf(rules);
    }
}
