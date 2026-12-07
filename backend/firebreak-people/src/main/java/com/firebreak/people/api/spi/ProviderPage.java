package com.firebreak.people.api.spi;

import com.firebreak.people.api.OnCallResponder;
import java.util.List;

/** The answer of a tool to a trigger: its incident id and who its escalation policy is paging. */
public record ProviderPage(String providerRef, List<OnCallResponder> responders) {

    public ProviderPage {
        responders = responders == null ? List.of() : List.copyOf(responders);
    }
}
