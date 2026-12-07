package com.firebreak.catalog.api;

import com.firebreak.common.ValidationException;
import java.util.List;

/** Fixed service tiers, 1 = most critical (decision J1). Not configurable per organisation. */
public enum Tier {
    TIER_1, TIER_2, TIER_3, TIER_4;

    /** Exact, case-sensitive parse; a null value means "no tier". */
    public static Tier parse(String value) {
        if (value == null) {
            return null;
        }
        for (Tier t : values()) {
            if (t.name().equals(value)) {
                return t;
            }
        }
        throw new ValidationException("Invalid service", List.of("tier: must be one of TIER_1, TIER_2, TIER_3, TIER_4"));
    }
}
