package com.firebreak.people.api;

import java.time.Duration;
import java.util.List;

/** Paging and fatigue settings of an organisation (specs 3.6). fatigueThreshold null means fatigue prompts are off. */
public record PeopleSettings(List<PageChannel> defaultDirectChannels, Duration directAckTimeout, Duration fatigueThreshold) {

    public static PeopleSettings defaults() {
        return new PeopleSettings(List.of(PageChannel.PUSH, PageChannel.SMS, PageChannel.VOICE), Duration.ofMinutes(5), null);
    }

    public PeopleSettings {
        defaultDirectChannels = defaultDirectChannels == null ? List.of() : List.copyOf(defaultDirectChannels);
    }
}
