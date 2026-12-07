package com.firebreak.app.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.OrgId;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-APP-FAN-010, 021: a NOTIFY payload carries ids and a reference, stays under the limit, and never truncates. */
class NotifyPayloadTest {

    private final OrgId org = new OrgId(UUID.randomUUID());

    private PushMessage message(String ref) {
        UUID incident = UUID.randomUUID();
        return new PushMessage(UUID.randomUUID(), Topic.incident(incident), org, "ParticipantJoined", incident, ref);
    }

    @Test
    void roundTripsEveryField() {
        PushMessage m = message("/api/v1/incidents/x");

        NotifyPayload.Decoded d = NotifyPayload.decode(NotifyPayload.encode(m, "node-1"));

        assertThat(d.nodeId()).isEqualTo("node-1");
        assertThat(d.message()).isEqualTo(m);
    }

    @Test
    void optionalFieldsMayBeAbsent() {
        PushMessage m = new PushMessage(UUID.randomUUID(), Topic.org(org.value()), org, "PlanChanged", null, null);

        assertThat(NotifyPayload.decode(NotifyPayload.encode(m, "n")).message()).isEqualTo(m);
    }

    @Test
    void aHugeReferenceIsRejectedNeverTruncated() {
        assertThatThrownBy(() -> NotifyPayload.encode(message("x".repeat(50_000)), "n"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thePayloadJustUnderTheLimitIsAcceptedAndRoundTrips() {
        int overhead = NotifyPayload.encode(message(""), "n").getBytes(StandardCharsets.UTF_8).length;
        String ref = "r".repeat(NotifyPayload.MAX_BYTES - 1 - overhead);
        PushMessage m = message(ref);

        String payload = NotifyPayload.encode(m, "n");

        assertThat(payload.getBytes(StandardCharsets.UTF_8).length).isEqualTo(NotifyPayload.MAX_BYTES - 1);
        assertThat(NotifyPayload.decode(payload).message()).isEqualTo(m);
        assertThatThrownBy(() -> NotifyPayload.encode(message(ref + "r"), "n")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void multiByteTextCountsInBytesNotCharacters() {
        int overhead = NotifyPayload.encode(message(""), "n").getBytes(StandardCharsets.UTF_8).length;
        String ref = "€".repeat((NotifyPayload.MAX_BYTES - overhead) / 3 + 1); // 3 bytes each

        assertThatThrownBy(() -> NotifyPayload.encode(message(ref), "n")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thePayloadCarriesNoEventBody() {
        String payload = NotifyPayload.encode(message("/api/v1/incidents/x"), "n");

        assertThat(payload).contains("\"e\"", "\"t\"", "\"o\"", "\"k\"").doesNotContain("actor", "body", "title");
    }

    @Test
    void garbageIsRefused() {
        for (String bad : new String[] {"", "not json", "{}", "{\"n\":\"x\"}", "[1,2]"}) {
            assertThatThrownBy(() -> NotifyPayload.decode(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
