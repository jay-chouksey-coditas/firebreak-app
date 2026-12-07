package com.firebreak.admin.api;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Set;

/** Organisation settings other modules need. Working days are fixed Mon-Fri, no holidays (decision G4). */
public record OrgSettings(String name, ZoneId timeZone, Set<DayOfWeek> workingDays) {

    public static final Set<DayOfWeek> MON_FRI = Set.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);

    public OrgSettings {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        Objects.requireNonNull(timeZone, "timeZone");
        workingDays = Set.copyOf(workingDays);
    }
}
