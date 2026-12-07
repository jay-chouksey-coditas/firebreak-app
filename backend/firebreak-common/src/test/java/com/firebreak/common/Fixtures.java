package com.firebreak.common;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

final class Fixtures {
    static final UUID UUID_A = UUID.fromString("3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10");
    static final UUID UUID_B = UUID.fromString("7c1d9e02-5a44-4b3f-8e6a-2d9f0b1c3a55");
    static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-03T10:15:30.123456789Z"), ZoneId.of("UTC"));
    static final Clock IST_CLOCK = Clock.fixed(Instant.parse("2026-12-03T10:15:30.123456789Z"), ZoneId.of("Asia/Kolkata"));

    record IdType(String name, Class<?> type, Function<UUID, Object> factory) {}

    static final List<IdType> ID_TYPES = List.of(
            new IdType("OrgId", OrgId.class, OrgId::new),
            new IdType("UserId", UserId.class, UserId::new),
            new IdType("TeamId", TeamId.class, TeamId::new),
            new IdType("ServiceId", ServiceId.class, ServiceId::new),
            new IdType("IncidentId", IncidentId.class, IncidentId::new));

    private Fixtures() {}
}
