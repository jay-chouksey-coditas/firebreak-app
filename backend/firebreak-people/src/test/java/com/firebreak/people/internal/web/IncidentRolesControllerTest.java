package com.firebreak.people.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.common.UserId;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.api.events.RoleAssigned;
import com.firebreak.people.api.events.RoleHandedOver;
import com.firebreak.people.api.events.RoleUnassigned;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-PPL-ROLE-001..019 (REST shape), 030..042, ACC-001..003. */
class IncidentRolesControllerTest {

    private final WebHarness h = new WebHarness();
    private final String base = "/api/v1/incidents/" + h.f.w.inc1.value() + "/roles";

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private RoleDefinitionId role(String key) {
        return h.f.roles.requireKey(h.f.w.orgA, key).id();
    }

    private static String user(UserId u) {
        return "{\"userId\":\"" + u.value() + "\"}";
    }

    @Test
    void currentListsEverySlotIncludingEmptyOnes() throws Exception {
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(4)).andExpect(jsonPath("$[0].roleKey").value("IC"))
                .andExpect(jsonPath("$[0].userId").doesNotExist());
    }

    @Test
    void assignReturnsTheRowAndMakesTheUserAParticipant() throws Exception {
        call(json(put(base + "/" + role("SCRIBE").value()), "{\"userId\":\"" + h.f.w.bob.value() + "\",\"note\":\"takes notes\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roleKey").value("SCRIBE")).andExpect(jsonPath("$.userId").value(h.f.w.bob.value().toString()))
                .andExpect(jsonPath("$.kind").value("ASSIGNED"));
        call(get("/api/v1/incidents/" + h.f.w.inc1.value() + "/participants")).andExpect(jsonPath("$[0].userId").value(h.f.w.bob.value().toString()));
        assertThat(h.f.events.of(RoleAssigned.class)).hasSize(1);
    }

    @Test
    void reassignMarksTheKindAndHistoryKeepsBothRows() throws Exception {
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.bob))).andExpect(status().isOk());
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.carol))).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("REASSIGNED"));
        call(get(base + "/history")).andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].endedReason").value("REPLACED"));
    }

    @Test
    void handoverNeedsANoteAndRecordsIt() throws Exception {
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.bob))).andExpect(status().isOk());
        call(json(post(base + "/" + role("SCRIBE").value() + "/handover"), "{\"toUserId\":\"" + h.f.w.carol.value() + "\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.details[0]").value(org.hamcrest.Matchers.containsString("note")));
        call(json(post(base + "/" + role("SCRIBE").value() + "/handover"), "{\"toUserId\":\"" + h.f.w.carol.value() + "\",\"note\":\"   \"}"))
                .andExpect(status().isUnprocessableEntity());
        assertThat(h.f.events.of(RoleHandedOver.class)).isEmpty();
        call(json(post(base + "/" + role("SCRIBE").value() + "/handover"), "{\"toUserId\":\"" + h.f.w.carol.value() + "\",\"note\":\"shift over\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("HANDOVER")).andExpect(jsonPath("$.handoverNote").value("shift over"));
        assertThat(h.f.events.of(RoleHandedOver.class)).hasSize(1);
    }

    @Test
    void handoverByANonHolderResponderIs403() throws Exception {
        h.f.assignments.assign(h.f.w.inc1, role("IC"), h.f.w.alice, null);
        h.f.assignments.assign(h.f.w.inc1, role("SCRIBE"), h.f.w.bob, null);
        h.f.w.as(h.f.w.dan);
        call(json(post(base + "/" + role("SCRIBE").value() + "/handover"), "{\"toUserId\":\"" + h.f.w.carol.value() + "\",\"note\":\"n\"}"))
                .andExpect(status().isForbidden());
        assertThat(h.f.assignments.holderOf(h.f.w.inc1, "SCRIBE")).contains(h.f.w.bob);
    }

    @Test
    void handoverOfAnEmptyRoleIs409() throws Exception {
        call(json(post(base + "/" + role("TECH_LEAD").value() + "/handover"), "{\"toUserId\":\"" + h.f.w.carol.value() + "\",\"note\":\"n\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void unassignIsIdempotentButTheIcOfAnOpenIncidentIs409() throws Exception {
        call(delete(base + "/" + role("SCRIBE").value())).andExpect(status().isNoContent());
        assertThat(h.f.events.of(RoleUnassigned.class)).isEmpty();
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.bob))).andExpect(status().isOk());
        call(delete(base + "/" + role("SCRIBE").value())).andExpect(status().isNoContent());
        assertThat(h.f.events.of(RoleUnassigned.class)).hasSize(1);
        h.f.assignments.assign(h.f.w.inc1, role("IC"), h.f.w.alice, null);
        call(delete(base + "/" + role("IC").value())).andExpect(status().isConflict());
        assertThat(h.f.assignments.holderOf(h.f.w.inc1, "IC")).contains(h.f.w.alice);
    }

    @Test
    void viewerMayReadButNotAssign() throws Exception {
        h.f.w.as(h.f.w.vera);
        call(get(base)).andExpect(status().isOk());
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.bob))).andExpect(status().isForbidden());
        assertThat(h.f.events.of(RoleAssigned.class)).isEmpty();
    }

    @Test
    void pagedViewerCountsAsCanEdit() throws Exception {
        h.f.w.incidents.addMember(h.f.w.inc1, h.f.w.vera, com.firebreak.people.internal.port.IncidentPort.MemberReason.PAGED);
        h.f.w.as(h.f.w.vera);
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.bob))).andExpect(status().isOk());
    }

    @Test
    void invalidInputsAre422OrNotFound() throws Exception {
        call(json(put(base + "/" + role("SCRIBE").value()), "{}")).andExpect(status().isUnprocessableEntity());
        call(json(put(base + "/" + role("SCRIBE").value()), user(new UserId(UUID.randomUUID())))).andExpect(status().isUnprocessableEntity());
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.zoe))).andExpect(status().isUnprocessableEntity());
        call(json(put(base + "/" + role("SCRIBE").value()), user(h.f.w.rita))).andExpect(status().isUnprocessableEntity());
        call(json(put(base + "/" + UUID.randomUUID()), user(h.f.w.bob))).andExpect(status().isNotFound());
        call(json(put("/api/v1/incidents/" + UUID.randomUUID() + "/roles/" + role("IC").value()), user(h.f.w.bob))).andExpect(status().isNotFound());
        assertThat(h.f.events.of(RoleAssigned.class)).isEmpty();
    }

    @Test
    void assigningOnAnEndedIncidentIs409() throws Exception {
        call(json(put("/api/v1/incidents/" + h.f.w.incRes.value() + "/roles/" + role("SCRIBE").value()), user(h.f.w.bob))).andExpect(status().isConflict());
    }
}
