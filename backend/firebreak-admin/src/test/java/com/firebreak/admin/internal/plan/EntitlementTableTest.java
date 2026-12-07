package com.firebreak.admin.internal.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.Feature;
import com.firebreak.admin.api.Plan;
import org.junit.jupiter.api.Test;

class EntitlementTableTest {

    @Test
    void freeHasNoPaidFeaturePaidHasAll() {
        for (Feature f : Feature.values()) {
            assertThat(EntitlementTable.has(Plan.FREE, f)).as("FREE " + f).isFalse();
            assertThat(EntitlementTable.has(Plan.PAID, f)).as("PAID " + f).isTrue();
        }
    }

    @Test
    void maxStatusPagesIsOneOnBothPlans() {
        assertThat(EntitlementTable.maxStatusPages(Plan.FREE)).isEqualTo(1);
        assertThat(EntitlementTable.maxStatusPages(Plan.PAID)).isEqualTo(1);
    }

    @Test
    void coreFeaturesAreNotModelledAsGated() {
        assertThat(Feature.values()).hasSize(6);
    }

    @Test
    void auditRetentionLimit() {
        assertThat(EntitlementTable.maxAuditRetentionDays(Plan.FREE)).isEqualTo(365);
        assertThat(EntitlementTable.maxAuditRetentionDays(Plan.PAID)).isEqualTo(Integer.MAX_VALUE);
    }
}
