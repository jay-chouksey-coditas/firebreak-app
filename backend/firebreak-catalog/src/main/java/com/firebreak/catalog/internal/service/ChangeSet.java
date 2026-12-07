package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.internal.domain.ServiceRules;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Which fields of a service a draft changes. The key never counts: it is immutable. */
public final class ChangeSet {

    public static final String NAME = "name";
    public static final String OWNING_TEAM = "owningTeamId";
    public static final String TIER = "tier";
    public static final String ON_CALL = "onCallRef";
    public static final String ALERT_RULES = "alertMatchRules";
    public static final String OWNER_MISSING = "ownerMissing";

    private ChangeSet() {}

    /** Changed field names in a fixed order. Alert match rules are compared as a set (their order is irrelevant). */
    public static Set<String> diff(ServiceView before, ServiceDraft after) {
        Set<String> changed = new LinkedHashSet<>();
        if (!before.name().equals(ServiceRules.normalizeName(after.name()))) {
            changed.add(NAME);
        }
        if (!before.owningTeamId().equals(after.owningTeamId())) {
            changed.add(OWNING_TEAM);
        }
        if (before.tier() != after.tier()) {
            changed.add(TIER);
        }
        if (!Objects.equals(before.onCallRef(), after.onCallRef())) {
            changed.add(ON_CALL);
        }
        if (!new HashSet<>(before.alertMatchRules()).equals(new HashSet<>(after.alertMatchRules()))) {
            changed.add(ALERT_RULES);
        }
        return changed;
    }
}
