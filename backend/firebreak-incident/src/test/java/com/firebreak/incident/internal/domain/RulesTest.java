package com.firebreak.incident.internal.domain;

import static com.firebreak.incident.api.IncidentState.CLOSED;
import static com.firebreak.incident.api.IncidentState.DECLARED;
import static com.firebreak.incident.api.IncidentState.DECLINED;
import static com.firebreak.incident.api.IncidentState.DETECTED;
import static com.firebreak.incident.api.IncidentState.IDENTIFIED;
import static com.firebreak.incident.api.IncidentState.INVESTIGATING;
import static com.firebreak.incident.api.IncidentState.MITIGATED;
import static com.firebreak.incident.api.IncidentState.POST_INCIDENT_REVIEW;
import static com.firebreak.incident.api.IncidentState.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.incident.api.IncidentState;
import org.junit.jupiter.api.Test;

class RulesTest {

    @Test
    void activeStatesMoveFreelyAmongThemselvesAndToResolved() {
        for (IncidentState a : new IncidentState[] {DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED}) {
            assertThat(TransitionRules.isAllowed(a, RESOLVED)).isTrue();
            assertThat(TransitionRules.isAllowed(a, a)).isFalse();
            assertThat(TransitionRules.isAllowed(a, CLOSED)).isFalse();
            assertThat(TransitionRules.isReopen(a, INVESTIGATING)).isFalse();
        }
        assertThat(TransitionRules.isAllowed(DECLARED, MITIGATED)).isTrue();
    }

    @Test
    void reopenFromResolvedAndReviewOnly() {
        assertThat(TransitionRules.isAllowed(RESOLVED, MITIGATED)).isTrue();
        assertThat(TransitionRules.isReopen(RESOLVED, MITIGATED)).isTrue();
        assertThat(TransitionRules.isReopen(POST_INCIDENT_REVIEW, INVESTIGATING)).isTrue();
        assertThat(TransitionRules.isAllowed(RESOLVED, DECLARED)).isFalse();
    }

    @Test
    void terminalAndTriageStatesHaveNoTransitions() {
        for (IncidentState to : IncidentState.values()) {
            assertThat(TransitionRules.isAllowed(CLOSED, to)).isFalse();
            assertThat(TransitionRules.isAllowed(DECLINED, to)).isFalse();
            assertThat(TransitionRules.isAllowed(DETECTED, to)).isFalse();
        }
    }

    @Test
    void pirPolicy() {
        assertThat(PirPolicy.isRequired(true, false)).isTrue();
        assertThat(PirPolicy.isRequired(true, true)).isFalse();
        assertThat(PirPolicy.isRequired(false, false)).isFalse();
        assertThat(PirPolicy.isRequired(null, false)).isFalse();
    }
}
