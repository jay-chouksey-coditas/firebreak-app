package com.firebreak.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.app.AppIntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** TC-APP-ERR-013, 020, BOOT-005, BOOT-012 and catalog compatibility: /api/v1 conventions on the live application. */
class ApiErrorConventionsTest extends AppIntegrationTest {

    private JsonNode expectApiError(Resp r, int status, String code) {
        assertThat(r.status()).isEqualTo(status);
        JsonNode n = r.json(mapper);
        assertThat(n.get("code").asString()).isEqualTo(code);
        assertThat(n.get("traceId").asString()).isNotBlank().isEqualTo(r.header("X-Trace-Id"));
        assertThat(r.body()).doesNotContain("Exception", "at com.", "java.lang", "stackTrace");
        return n;
    }

    @Test
    void unknownApiRouteIsApiError404ForASignedInCaller() throws Exception {
        TestOrg org = signUpOrg();

        expectApiError(get("/api/v1/nope", sessionOf(org)), 404, "NOT_FOUND");
    }

    @Test
    void unversionedApiPathIs404ApiError() throws Exception {
        expectApiError(get("/api/incidents"), 404, "NOT_FOUND");
    }

    @Test
    void malformedJsonBodyIs400ApiError() throws Exception {
        TestOrg org = signUpOrg();

        expectApiError(call("POST", "/api/v1/services", "Bearer " + sessionOf(org), "{not json"), 400, "BAD_REQUEST");
    }

    @Test
    void catalogKeepsItsOwn422ForValidation() throws Exception {
        TestOrg org = signUpOrg();

        JsonNode n = expectApiError(call("POST", "/api/v1/services", "Bearer " + sessionOf(org), "{}"), 422, "VALIDATION_FAILED");
        assertThat(n.get("details")).isNotEmpty();
    }

    @Test
    void adminValidationUsesTheAppDefault400() throws Exception {
        expectApiError(call("POST", "/api/v1/orgs", null, "{}"), 400, "VALIDATION_FAILED");
    }

    @Test
    void everyResponseCarriesATraceIdAndAnIncomingOneIsKept() throws Exception {
        assertThat(get("/actuator/health").header("X-Trace-Id")).isNotBlank();
        var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/api/v1/services"))
                .header("X-Trace-Id", "trace-from-client-123");
        var response = java.net.http.HttpClient.newHttpClient().send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(response.headers().firstValue("X-Trace-Id")).contains("trace-from-client-123");
        assertThat(mapper.readTree(response.body()).get("traceId").asString()).isEqualTo("trace-from-client-123");
    }

    @Test
    void anUnsafeIncomingTraceIdIsReplaced() throws Exception {
        var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/actuator/health"))
                .header("X-Trace-Id", "bad id with spaces <script>");
        var response = java.net.http.HttpClient.newHttpClient().send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(response.headers().firstValue("X-Trace-Id").orElse("")).matches("[A-Za-z0-9._-]{8,64}");
    }
}
