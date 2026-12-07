package com.firebreak.admin.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.auth.AccountService;
import com.firebreak.admin.internal.auth.LoginService;
import com.firebreak.admin.internal.auth.SessionService;
import com.firebreak.admin.internal.auth.TotpService;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.FirebreakException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.ValidationException;
import com.firebreak.common.ApiError;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.WebApplicationContext;

/**
 * Base for tests that run the real admin beans and web layer (see {@link AdminTestContext}). The Spring context is
 * shared by every subclass, so each test works in organisations and emails of its own; the clock and the fakes are
 * reset before each test.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@org.springframework.test.context.ContextConfiguration(classes = {AdminTestContext.class, ApiIT.ErrorMapping.class})
@TestPropertySource(properties = {
        "firebreak.admin.auth.argon2-memory-kib=256",
        "firebreak.admin.auth.argon2-iterations=1",
        "firebreak.base-url=https://app.test"})
public abstract class ApiIT {

    /** What firebreak-app's handler does for the shared exceptions, so status codes can be asserted here. */
    @RestControllerAdvice
    static class ErrorMapping {
        @ExceptionHandler(FirebreakException.class)
        ResponseEntity<ApiError> map(FirebreakException e) {
            HttpStatus status = e instanceof NotFoundException ? HttpStatus.NOT_FOUND
                    : e instanceof ForbiddenException ? HttpStatus.FORBIDDEN
                    : e instanceof ConflictException ? HttpStatus.CONFLICT
                    : e instanceof ValidationException ? HttpStatus.BAD_REQUEST
                    : e instanceof UnauthorizedException ? HttpStatus.UNAUTHORIZED : HttpStatus.INTERNAL_SERVER_ERROR;
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                    .body(new ApiError(e.code(), e.getMessage(), List.of(), null));
        }
    }

    protected static final String PASSWORD = "correct horse battery";
    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired protected WebApplicationContext wac;
    @Autowired protected MutableClock clock;
    @Autowired protected FakeAuthEmailSender emails;
    @Autowired protected FakeBillingProvider billing;
    @Autowired protected FakeAdminNotifier notifier;
    @Autowired protected CapturedEvents events;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected AccountService accounts;
    @Autowired protected UserService users;
    @Autowired protected LoginService loginService;
    @Autowired protected TotpService totp;
    @Autowired protected SessionService sessions;

    protected MockMvc mvc;

    @BeforeEach
    void resetShared() {
        clock.set(AdminTestContext.START);
        emails.reset();
        billing.reset();
        notifier.reset();
        events.clear();
        mvc = webAppContextSetup(wac).build();
    }

    /** An email no other test uses. */
    protected static String uniqueEmail(String prefix) {
        return prefix + SEQ.incrementAndGet() + "-" + Long.toString(System.nanoTime(), 36) + "@acme.io";
    }

    protected static String totpNow(String secretBase32, java.time.Instant at) {
        return TotpService.code(TotpService.fromBase32(secretBase32), TotpService.stepOf(at));
    }

    // ------------------------------------------------------------------ fixtures

    /** A new FREE organisation with its Admin, who signed up with {@link #PASSWORD}. */
    protected UserRecord signUpAdmin() {
        int n = SEQ.incrementAndGet();
        return accounts.signUp("Org " + n, "Admin " + n, uniqueEmail("admin"), PASSWORD);
    }

    /** Invites a user of that role to the Admin's organisation and accepts the invite, so they can sign in. */
    protected UserRecord activeUser(UserRecord admin, OrgRole role) {
        String email = uniqueEmail(role.name().toLowerCase());
        UserRecord invited = users.invite(admin.orgId(), new Actor.UserActor(admin.id()), "User " + email, email, role, false);
        accounts.acceptInvite(tokenIn(emails.sent.get(emails.sent.size() - 1).link()), PASSWORD);
        return users.get(admin.orgId(), invited.id());
    }

    /** A full session (no TOTP step) created directly, for tests that are not about login. */
    protected String sessionOf(UserRecord user) {
        return sessions.create(user.orgId(), user.id(), false);
    }

    protected static String tokenIn(java.net.URI link) {
        String s = link.toString();
        return s.substring(s.indexOf("token=") + 6);
    }

    protected static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    protected org.springframework.test.web.servlet.ResultActions call(HttpMethod method, String path, String token, String json)
            throws Exception {
        return mvc.perform(req(method, path, token, json));
    }

    protected static tools.jackson.databind.JsonNode json(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString());
    }

    protected MockHttpServletRequestBuilder req(HttpMethod method, String path, String token, String json) {
        MockHttpServletRequestBuilder b = request(method, path);
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        if (json != null) {
            b.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return b;
    }
}
