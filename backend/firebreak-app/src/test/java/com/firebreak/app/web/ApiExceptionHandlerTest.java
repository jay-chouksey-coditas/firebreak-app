package com.firebreak.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ApiExceptionHandlerTest.ThrowingController.class)
class ApiExceptionHandlerTest {

    static class IncidentNotFoundException extends NotFoundException {
        IncidentNotFoundException() {
            super("Incident not found");
        }
    }

    record Body(OrgId orgId) {}

    @RestController
    static class ThrowingController {
        @GetMapping("/test/not-found") String nf() { throw new NotFoundException("Incident not found"); }
        @GetMapping("/test/subclass") String sub() { throw new IncidentNotFoundException(); }
        @GetMapping("/test/forbidden") String fb() { throw new ForbiddenException("Not allowed"); }
        @GetMapping("/test/conflict") String cf() { throw new ConflictException("Version conflict", new SQLException("... user=admin pwd=x")); }
        @GetMapping("/test/validation") String va() { throw new ValidationException("Invalid", List.of("title is required", "severity is unknown")); }
        @GetMapping("/test/coded") String coded() { throw ConflictException.withCode("SEAT_LIMIT_FREE", "Free plan seat limit reached"); }
        @GetMapping("/test/unauthorized") String unauth() { throw new UnauthorizedException("Bad credentials"); }
        @GetMapping("/test/boom") String boom() { throw new IllegalStateException("db password=s3cr3t"); }
        @GetMapping("/test/null-message") String nm() { throw new NotFoundException(null); }
        @GetMapping("/test/deep") String deep() {
            Throwable t = new RuntimeException("leaf");
            for (int i = 0; i < 1000; i++) t = new RuntimeException("level " + i, t);
            throw new ConflictException("Deep", t);
        }
        @GetMapping("/test/cycle") String cycle() {
            RuntimeException a = new RuntimeException("a");
            RuntimeException b = new RuntimeException("b", a);
            a.addSuppressed(b);
            throw new IllegalStateException("cyc", b);
        }
        @PostMapping("/test/body") String body(@RequestBody Body b) { return "ok"; }
    }

    @Value("${local.server.port}") int port;
    @Autowired JsonMapper mapper;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> call(String method, String path, String body, String contentType) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        var pub = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        b.method(method, pub);
        if (contentType != null) b.header("Content-Type", contentType);
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode expectApiError(HttpResponse<String> r, int status, String code) throws Exception {
        assertThat(r.statusCode()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        JsonNode n = mapper.readTree(r.body());
        assertThat(n.propertyNames()).containsExactly("code", "message", "details", "traceId");
        assertThat(n.get("code").asString()).isEqualTo(code);
        assertThat(n.get("details").isArray()).isTrue();
        assertNoInternals(r.body());
        return n;
    }

    private static void assertNoInternals(String body) {
        assertThat(body).doesNotContain("s3cr3t", "pwd=", "SQLException", "IllegalStateException", "java.lang",
                "com.firebreak", "stackTrace", "at com.", "Exception");
    }

    @Test
    void firebreakExceptionsMapToStatuses() throws Exception {
        assertThat(expectApiError(call("GET", "/test/not-found", null, null), 404, "NOT_FOUND").get("message").asString())
                .isEqualTo("Incident not found");
        expectApiError(call("GET", "/test/subclass", null, null), 404, "NOT_FOUND");
        expectApiError(call("GET", "/test/forbidden", null, null), 403, "FORBIDDEN");
        assertThat(expectApiError(call("GET", "/test/conflict", null, null), 409, "CONFLICT").get("message").asString())
                .isEqualTo("Version conflict");
        var v = expectApiError(call("GET", "/test/validation", null, null), 400, "VALIDATION_FAILED");
        assertThat(v.get("details")).hasSize(2);
        assertThat(v.get("details").get(0).asString()).isEqualTo("title is required");
    }

    @Test
    void customCodesAndUnauthorizedAreMapped() throws Exception {
        var n = expectApiError(call("GET", "/test/coded", null, null), 409, "SEAT_LIMIT_FREE");
        assertThat(n.get("message").asString()).isEqualTo("Free plan seat limit reached");
        expectApiError(call("GET", "/test/unauthorized", null, null), 401, "UNAUTHORIZED");
    }

    @Test
    void unexpectedErrorsAreGeneric500() throws Exception {
        var n = expectApiError(call("GET", "/test/boom", null, null), 500, "INTERNAL_ERROR");
        assertThat(n.get("message").asString()).isEqualTo("Internal error");
        expectApiError(call("GET", "/test/cycle", null, null), 500, "INTERNAL_ERROR");
    }

    @Test
    void nullMessageGetsDefaultAndDeepCausesAreIgnored() throws Exception {
        assertThat(expectApiError(call("GET", "/test/null-message", null, null), 404, "NOT_FOUND").get("message").asString())
                .isNotBlank();
        var n = expectApiError(call("GET", "/test/deep", null, null), 409, "CONFLICT");
        assertThat(n.get("message").asString()).isEqualTo("Deep");
    }

    @Test
    void frameworkErrorsUseApiErrorToo() throws Exception {
        expectApiError(call("POST", "/test/body", "{not json", "application/json"), 400, "BAD_REQUEST");
        expectApiError(call("POST", "/test/body", "{\"orgId\":\"nope\"}", "application/json"), 400, "BAD_REQUEST");
        expectApiError(call("GET", "/no/such/route", null, null), 404, "NOT_FOUND");
        expectApiError(call("POST", "/test/not-found", "{}", "application/json"), 405, "METHOD_NOT_ALLOWED");
        expectApiError(call("POST", "/test/body", "x", "text/plain"), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void validRequestStillWorks() throws Exception {
        var r = call("POST", "/test/body", "{\"orgId\":\"3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10\"}", "application/json");
        assertThat(r.statusCode()).isEqualTo(200);
    }
}
