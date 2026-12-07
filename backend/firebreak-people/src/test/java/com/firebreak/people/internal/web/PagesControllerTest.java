package com.firebreak.people.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.testsupport.Fixtures;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-PPL-PAGE-001, 007, 008, 010, 030..039; ACK-002, 003, 020..022, 028, 037; ACC-022, 024. */
class PagesControllerTest {

    private final WebHarness h = new WebHarness();
    private final String inc = "/api/v1/incidents/" + h.f.w.inc1.value();

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String personBody(Fixtures.World w, com.firebreak.common.UserId u) {
        return "{\"targetType\":\"PERSON\",\"targetId\":\"" + u.value() + "\"}";
    }

    private PageView pageBob() {
        return h.f.paging.page(h.f.w.inc1, PageTarget.person(h.f.w.bob), PageOptions.none());
    }

    @Test
    void pagingAPersonIs201AndSentDirectly() throws Exception {
        call(json(post(inc + "/pages"), personBody(h.f.w, h.f.w.bob))).andExpect(status().isCreated()).andExpect(jsonPath("$.targetType").value("PERSON"))
                .andExpect(jsonPath("$.route").value("DIRECT")).andExpect(jsonPath("$.reason").value("MANUAL"))
                .andExpect(jsonPath("$.state").value("DISPATCHED")).andExpect(jsonPath("$.recipients[0].userId").value(h.f.w.bob.value().toString()));
        assertThat(h.f.push.calls).hasSize(1);
    }

    @Test
    void pagingAServiceUsesTheTool() throws Exception {
        h.f.pagerduty.responders = List.of(new OnCallResponder(null, "Carol", "carol@example.test", 1, null));
        call(json(post(inc + "/pages"), "{\"targetType\":\"SERVICE\",\"targetId\":\"" + h.f.w.svcPd.value() + "\",\"message\":\"db down\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.route").value("ON_CALL_TOOL")).andExpect(jsonPath("$.tool").value("PAGERDUTY"));
        assertThat(h.f.pagerduty.triggers).hasSize(1);
    }

    @Test
    void invalidPageRequestsAre422() throws Exception {
        call(json(post(inc + "/pages"), "{}")).andExpect(status().isUnprocessableEntity());
        call(json(post(inc + "/pages"), "{\"targetType\":\"ROBOT\",\"targetId\":\"" + h.f.w.bob.value() + "\"}")).andExpect(status().isUnprocessableEntity());
        call(json(post(inc + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + UUID.randomUUID() + "\"}")).andExpect(status().isUnprocessableEntity());
        call(json(post(inc + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + h.f.w.rita.value() + "\"}")).andExpect(status().isUnprocessableEntity());
        call(json(post(inc + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + h.f.w.bob.value() + "\",\"channels\":[\"FAX\"]}"))
                .andExpect(status().isUnprocessableEntity());
        call(json(post(inc + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + h.f.w.bob.value() + "\",\"channels\":[\"SMS\",\"SMS\"]}"))
                .andExpect(status().isUnprocessableEntity());
        call(json(post(inc + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + h.f.w.bob.value() + "\",\"message\":\"" + "m".repeat(8001) + "\"}"))
                .andExpect(status().isUnprocessableEntity());
        call(get(inc + "/pages")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void customChannelOrderIsHonoured() throws Exception {
        call(json(post(inc + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + h.f.w.bob.value() + "\",\"channels\":[\"SMS\"]}"))
                .andExpect(status().isCreated());
        assertThat(h.f.sms.calls).hasSize(1);
        assertThat(h.f.push.calls).isEmpty();
    }

    @Test
    void aViewerCannotPageButAPagedViewerCan() throws Exception {
        h.f.w.as(h.f.w.vera);
        call(json(post(inc + "/pages"), personBody(h.f.w, h.f.w.bob))).andExpect(status().isForbidden());
        h.f.w.incidents.addMember(h.f.w.inc1, h.f.w.vera, com.firebreak.people.internal.port.IncidentPort.MemberReason.PAGED);
        call(json(post(inc + "/pages"), personBody(h.f.w, h.f.w.bob))).andExpect(status().isCreated());
    }

    @Test
    void pagingAnEndedIncidentIs409() throws Exception {
        call(json(post("/api/v1/incidents/" + h.f.w.incRes.value() + "/pages"), personBody(h.f.w, h.f.w.bob))).andExpect(status().isConflict());
    }

    @Test
    void listAndCancel() throws Exception {
        PageView p = pageBob();
        call(get(inc + "/pages")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(p.id().value().toString()));
        call(post(inc + "/pages/" + p.id().value() + "/cancel")).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("CANCELLED"));
        call(post(inc + "/pages/" + p.id().value() + "/cancel")).andExpect(status().isConflict());
    }

    @Test
    void cancelOfAnUnknownPageOrOfAnotherIncidentIs404() throws Exception {
        PageView p = pageBob();
        call(post(inc + "/pages/" + UUID.randomUUID() + "/cancel")).andExpect(status().isNotFound());
        call(post("/api/v1/incidents/" + h.f.w.incR.value() + "/pages/" + p.id().value() + "/cancel")).andExpect(status().isNotFound());
    }

    @Test
    void sessionAcknowledgementByTheRecipient() throws Exception {
        PageView p = pageBob();
        h.f.w.as(h.f.w.bob);
        call(post("/api/v1/pages/" + p.id().value() + "/acknowledge")).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.ackSource").value("WEB")).andExpect(jsonPath("$.acknowledgedBy").value(h.f.w.bob.value().toString()));
        call(post("/api/v1/pages/" + p.id().value() + "/acknowledge")).andExpect(status().isOk());
    }

    @Test
    void acknowledgementByAnotherUserIs403AndWithoutSessionIs401() throws Exception {
        PageView p = pageBob();
        h.f.w.as(h.f.w.dan);
        call(post("/api/v1/pages/" + p.id().value() + "/acknowledge")).andExpect(status().isForbidden());
        h.anonymous();
        call(post("/api/v1/pages/" + p.id().value() + "/acknowledge")).andExpect(status().isUnauthorized());
        call(post("/api/v1/pages/" + UUID.randomUUID() + "/acknowledge").param("token", "garbage")).andExpect(status().isUnauthorized());
    }

    @Test
    void acknowledgingAnUnknownPageIs404() throws Exception {
        h.f.w.as(h.f.w.bob);
        call(post("/api/v1/pages/" + UUID.randomUUID() + "/acknowledge")).andExpect(status().isNotFound());
    }

    @Test
    void tokenLinkAcknowledgesWithoutASessionAndRevealsNoTitle() throws Exception {
        PageView p = pageBob();
        String token = h.f.tokens.issue(p.id(), h.f.w.bob);
        h.anonymous();
        call(post("/api/v1/pages/" + p.id().value() + "/ack").param("token", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACKNOWLEDGED")).andExpect(jsonPath("$.ackSource").value("LINK"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Checkout latency"))));
        call(post("/api/v1/pages/" + p.id().value() + "/ack").param("token", token)).andExpect(status().isOk());
    }

    @Test
    void tokenOfAnotherPageIs403TamperedIs401ExpiredIs410() throws Exception {
        PageView p = pageBob();
        PageView q = pageBob();
        h.anonymous();
        String forQ = h.f.tokens.issue(q.id(), h.f.w.bob);
        call(post("/api/v1/pages/" + p.id().value() + "/ack").param("token", forQ)).andExpect(status().isForbidden());
        call(post("/api/v1/pages/" + p.id().value() + "/ack").param("token", forQ + "x")).andExpect(status().isUnauthorized());
        String expiring = h.f.tokens.issue(p.id(), h.f.w.bob);
        h.f.clock.advance(Duration.ofHours(25));
        call(post("/api/v1/pages/" + p.id().value() + "/ack").param("token", expiring)).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("GONE"));
        call(post("/api/v1/pages/" + p.id().value() + "/acknowledge").param("token", expiring)).andExpect(status().isGone());
    }

    @Test
    void tokenAckOfARestrictedPageStillWorksButNeverShowsTheTitle() throws Exception {
        PageView p = h.f.paging.page(h.f.w.incR, PageTarget.person(h.f.w.bob), PageOptions.none());
        String token = h.f.tokens.issue(p.id(), h.f.w.bob);
        h.anonymous();
        call(post("/api/v1/pages/" + p.id().value() + "/ack").param("token", token)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(Fixtures.World.SECRET_TITLE))));
    }

    @Test
    void ackLinkEndpointIsMarkedPublic() throws Exception {
        var m = PagesController.class.getDeclaredMethod("acknowledgeByLink", UUID.class, String.class);
        assertThat(m.isAnnotationPresent(Public.class)).isTrue();
        assertThat(java.util.Arrays.stream(PagesController.class.getDeclaredMethods()).filter(x -> x.isAnnotationPresent(Public.class))).hasSize(1);
    }
}
