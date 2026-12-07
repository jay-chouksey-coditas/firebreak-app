package com.firebreak.app.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.ValidationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TopicTest {

    @Test
    void parsesIncidentAndOrgTopicsAndRoundTrips() {
        UUID id = UUID.randomUUID();

        assertThat(Topic.parse("incident:" + id)).isEqualTo(Topic.incident(id));
        assertThat(Topic.parse("org:" + id)).isEqualTo(Topic.org(id));
        assertThat(Topic.parse("incident:" + id).wire()).isEqualTo("incident:" + id);
    }

    @Test
    void rejectsEverythingElse() {
        for (String bad : new String[] {"incident:", "foo:" + UUID.randomUUID(), "incident:not-a-uuid", "x".repeat(300),
                "", ":" + UUID.randomUUID(), "incident", "INCIDENT:" + UUID.randomUUID(), "incident: " + UUID.randomUUID()}) {
            assertThatThrownBy(() -> Topic.parse(bad)).as(bad).isInstanceOf(ValidationException.class);
        }
        assertThatThrownBy(() -> Topic.parse(null)).isInstanceOf(ValidationException.class);
    }
}
