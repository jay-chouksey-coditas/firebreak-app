package com.firebreak.app;

import com.firebreak.admin.internal.apikey.ApiKeyService;
import com.firebreak.admin.internal.auth.SessionService;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.net.URI;
import java.util.UUID;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base for tests that run the whole assembled application on a random port. The database is in-process H2 in
 * PostgreSQL mode (no Docker needed), migrated by the real Flyway locations; anything that needs a real PostgreSQL
 * server (LISTEN/NOTIFY) lives in {@code PostgresOnlyTest}-style classes gated on {@code FIREBREAK_TEST_PG_URL}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AppIntegrationTest {

    public record Resp(int status, String body, HttpHeaders headers) {
        public JsonNode json(JsonMapper mapper) {
            return mapper.readTree(body);
        }

        public String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    @Value("${local.server.port}")
    protected int port;

    @Autowired
    protected JsonMapper mapper;

    @Autowired
    protected SessionService sessions;

    @Autowired
    protected ApiKeyService apiKeys;

    /** An organisation and its first Admin, created through the real public sign-up endpoint. */
    protected record TestOrg(OrgId org, UserId admin) {}

    protected TestOrg signUpOrg() throws Exception {
        String email = "admin-" + UUID.randomUUID() + "@example.test";
        Resp r = call("POST", "/api/v1/orgs", null, mapper.writeValueAsString(java.util.Map.of(
                "orgName", "Org " + UUID.randomUUID(), "name", "Test Admin", "email", email,
                "password", "Str0ng-Passw0rd-Example!")));
        if (r.status() != 201) {
            throw new AssertionError("sign-up failed: " + r.status() + " " + r.body());
        }
        var json = r.json(mapper);
        return new TestOrg(new OrgId(UUID.fromString(json.get("orgId").asString())),
                new UserId(UUID.fromString(json.get("userId").asString())));
    }

    /** A full (not enrolment-only) session of the org's Admin, as admin's login would issue after TOTP. */
    protected String sessionOf(TestOrg org) {
        return sessions.create(org.org(), org.admin(), false);
    }

    protected String apiKeyOf(TestOrg org, OrgRole role) {
        return apiKeys.create(org.org(), new Actor.SystemActor("test"), "test key", role, null).rawKey();
    }

    private final HttpClient client = HttpClient.newHttpClient();

    protected Resp call(String method, String path, String authorization, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        HttpResponse<String> r = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body(), r.headers());
    }

    protected Resp get(String path) throws Exception {
        return call("GET", path, null, null);
    }

    protected Resp get(String path, String token) throws Exception {
        return call("GET", path, "Bearer " + token, null);
    }
}
