package com.firebreak.admin.internal.access;

import static com.firebreak.admin.api.Capability.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PermissionMatrixTest {

    private static Set<Capability> allowedFor(OrgRole role) {
        Set<Capability> set = EnumSet.noneOf(Capability.class);
        for (Capability c : Capability.values()) {
            if (PermissionMatrix.allowed(role, c)) {
                set.add(c);
            }
        }
        return set;
    }

    @Test
    void adminHasEveryCapability() {
        assertThat(allowedFor(OrgRole.ADMIN)).containsExactlyInAnyOrder(Capability.values());
        assertThat(Capability.values()).hasSize(16);
    }

    @Test
    void responderHasExactlyTheDocumentedSet() {
        assertThat(allowedFor(OrgRole.RESPONDER)).containsExactlyInAnyOrder(VIEW_INCIDENTS, SUBSCRIBE, DECLARE_INCIDENT,
                ACT_IN_INCIDENT, EDIT_PIR, VIEW_REPORTS, EDIT_OWNED_SERVICE_LINKS, EDIT_OWN_PROFILE);
    }

    @Test
    void responderLacksEveryAdminOnlyCapability() {
        for (Capability c : new Capability[] {CONFIGURE_ORG, MANAGE_INTEGRATIONS, MANAGE_SEATS_PLAN, MANAGE_API_KEYS,
            MANAGE_SSO_SCIM, VIEW_AUDIT_LOG, MANAGE_CATALOG, MANAGE_USERS_TEAMS}) {
            assertThat(PermissionMatrix.allowed(OrgRole.RESPONDER, c)).as(c.name()).isFalse();
        }
    }

    @Test
    void viewerHasExactlyTheDocumentedSet() {
        assertThat(allowedFor(OrgRole.VIEWER)).containsExactlyInAnyOrder(VIEW_INCIDENTS, SUBSCRIBE, VIEW_REPORTS, EDIT_OWN_PROFILE);
    }

    @Test
    void everyoneCanEditTheirOwnProfile() {
        for (OrgRole r : OrgRole.values()) {
            assertThat(PermissionMatrix.allowed(r, EDIT_OWN_PROFILE)).isTrue();
        }
        assertThat(PermissionMatrix.pagedSeatless(EDIT_OWN_PROFILE)).isTrue();
    }

    @Test
    void seatlessPagedColumn() {
        Set<Capability> paged = EnumSet.noneOf(Capability.class);
        Arrays.stream(Capability.values()).filter(PermissionMatrix::pagedSeatless).forEach(paged::add);
        assertThat(paged).containsExactlyInAnyOrder(VIEW_INCIDENTS, SUBSCRIBE, ACT_IN_INCIDENT, VIEW_REPORTS, EDIT_OWN_PROFILE);
        assertThat(PermissionMatrix.pagedSeatless(DECLARE_INCIDENT)).isFalse();
        assertThat(PermissionMatrix.pagedSeatless(EDIT_PIR)).isFalse();
        assertThat(PermissionMatrix.pagedSeatless(VIEW_REPORTS)).isTrue();
    }

    @Test
    void aSeatlessPagedPersonNeverGainsMoreThanAViewerPlusActing() {
        for (Capability c : Capability.values()) {
            if (PermissionMatrix.pagedSeatless(c) && c != ACT_IN_INCIDENT) {
                assertThat(PermissionMatrix.allowed(OrgRole.VIEWER, c)).as(c.name()).isTrue();
            }
        }
    }
}
