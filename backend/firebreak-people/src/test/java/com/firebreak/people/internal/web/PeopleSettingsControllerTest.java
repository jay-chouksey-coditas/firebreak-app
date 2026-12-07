package com.firebreak.people.internal.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-PPL-SET-001/002/020/021 through REST. */
class PeopleSettingsControllerTest {

    private final WebHarness h = new WebHarness();

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    private static MockHttpServletRequestBuilder body(String json) {
        return put("/api/v1/people/settings").contentType(MediaType.APPLICATION_JSON).content(json);
    }

    @Test
    void anyResponderReadsTheDefaults() throws Exception {
        h.f.w.as(h.f.w.bob);
        call(get("/api/v1/people/settings")).andExpect(status().isOk()).andExpect(jsonPath("$.defaultDirectChannels[0]").value("PUSH"))
                .andExpect(jsonPath("$.defaultDirectChannels[1]").value("SMS")).andExpect(jsonPath("$.defaultDirectChannels[2]").value("VOICE"))
                .andExpect(jsonPath("$.directAckTimeout").value("PT5M")).andExpect(jsonPath("$.fatigueThreshold").doesNotExist());
    }

    @Test
    void adminUpdatesAndTheChangeIsRead() throws Exception {
        call(body("{\"defaultDirectChannels\":[\"SMS\",\"VOICE\"],\"directAckTimeout\":\"PT2M\",\"fatigueThreshold\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.directAckTimeout").value("PT2M"));
        call(get("/api/v1/people/settings")).andExpect(jsonPath("$.defaultDirectChannels.length()").value(2));
    }

    @Test
    void nonAdminCannotChangeSettings() throws Exception {
        h.f.w.as(h.f.w.bob);
        call(body("{\"defaultDirectChannels\":[\"SMS\"],\"directAckTimeout\":\"PT2M\"}")).andExpect(status().isForbidden());
        h.f.w.as(h.f.w.vera);
        call(body("{\"defaultDirectChannels\":[\"SMS\"],\"directAckTimeout\":\"PT2M\"}")).andExpect(status().isForbidden());
    }

    @Test
    void outOfBoundsValuesAre422AndNothingChanges() throws Exception {
        call(body("{\"defaultDirectChannels\":[],\"directAckTimeout\":\"PT2M\"}")).andExpect(status().isUnprocessableEntity());
        call(body("{\"defaultDirectChannels\":[\"SMS\",\"SMS\"],\"directAckTimeout\":\"PT2M\"}")).andExpect(status().isUnprocessableEntity());
        call(body("{\"defaultDirectChannels\":[\"SMS\"],\"directAckTimeout\":\"PT1S\"}")).andExpect(status().isUnprocessableEntity());
        call(get("/api/v1/people/settings")).andExpect(jsonPath("$.directAckTimeout").value("PT5M"));
    }

    @Test
    void settingsAreScopedToTheOrganisation() throws Exception {
        call(body("{\"defaultDirectChannels\":[\"SMS\"],\"directAckTimeout\":\"PT2M\"}")).andExpect(status().isOk());
        h.f.w.access.role(h.f.w.zoe, com.firebreak.admin.api.OrgRole.RESPONDER);
        h.f.w.as(h.f.w.orgB, h.f.w.zoe);
        call(get("/api/v1/people/settings")).andExpect(jsonPath("$.directAckTimeout").value("PT5M"));
    }
}
