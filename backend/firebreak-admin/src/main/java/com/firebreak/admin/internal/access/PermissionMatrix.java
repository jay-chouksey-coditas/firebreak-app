package com.firebreak.admin.internal.access;

import static com.firebreak.admin.api.Capability.*;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The org RBAC table of specs 3.5, in one place. Per-incident restriction (FR-DEC-07) is applied on top by
 * {@code incident.api.IncidentAccess}; Paid-only capabilities are gated separately by entitlements.
 */
public final class PermissionMatrix {

    private static final Map<OrgRole, Set<Capability>> BY_ROLE = new EnumMap<>(OrgRole.class);

    /** The "paged, no seat" column: valid for that one incident only. */
    private static final Set<Capability> PAGED_SEATLESS =
            EnumSet.of(VIEW_INCIDENTS, SUBSCRIBE, ACT_IN_INCIDENT, VIEW_REPORTS, EDIT_OWN_PROFILE);

    static {
        BY_ROLE.put(OrgRole.ADMIN, EnumSet.allOf(Capability.class));
        BY_ROLE.put(OrgRole.RESPONDER, EnumSet.of(VIEW_INCIDENTS, SUBSCRIBE, DECLARE_INCIDENT, ACT_IN_INCIDENT,
                EDIT_PIR, VIEW_REPORTS, EDIT_OWNED_SERVICE_LINKS, EDIT_OWN_PROFILE));
        BY_ROLE.put(OrgRole.VIEWER, EnumSet.of(VIEW_INCIDENTS, SUBSCRIBE, VIEW_REPORTS, EDIT_OWN_PROFILE));
    }

    private PermissionMatrix() {}

    public static boolean allowed(OrgRole role, Capability capability) {
        return BY_ROLE.get(role).contains(capability);
    }

    public static boolean pagedSeatless(Capability capability) {
        return PAGED_SEATLESS.contains(capability);
    }

    public static Set<Capability> capabilitiesOf(OrgRole role) {
        return Set.copyOf(BY_ROLE.get(role));
    }
}
