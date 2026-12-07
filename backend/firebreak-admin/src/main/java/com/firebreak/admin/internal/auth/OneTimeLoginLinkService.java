package com.firebreak.admin.internal.auth;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.spi.AuthEmailSender;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Single-use sign-in links for PAGED_PROVISIONAL users (A7). 15 minutes, only the SHA-256 is stored, invalid at
 * exactly its expiry (G-33), and issuing a new link retires the earlier ones for that person (G-35). A person
 * who was converted to a paid role no longer gets links and old ones stop working (G-36).
 */
@Service
public class OneTimeLoginLinkService {

    public static final Duration TTL = Duration.ofMinutes(15);
    public static final String INVALID_LINK = "INVALID_LINK";

    /** A started session and where the person goes next. */
    public record SignedIn(String sessionToken, Optional<IncidentId> incident) {}

    private static final Logger log = LoggerFactory.getLogger(OneTimeLoginLinkService.class);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final UserService users;
    private final SessionService sessions;
    private final AuthEmailSender emails;
    private final LoginRateLimiter limiter;
    private final String baseUrl;

    OneTimeLoginLinkService(JdbcClient jdbc, Clock clock, UserService users, SessionService sessions,
            AuthEmailSender emails, LoginRateLimiter limiter,
            @Value("${firebreak.base-url:http://localhost:5173}") String baseUrl) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.users = users;
        this.sessions = sessions;
        this.emails = emails;
        this.limiter = limiter;
        this.baseUrl = baseUrl;
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    /** @return the raw token; it exists only in the link */
    public String issue(OrgId org, UserId user, Optional<IncidentId> incident) {
        Instant now = Instant.now(clock);
        jdbc.sql("update one_time_login_link set used_at = ? where user_id = ? and used_at is null")
                .params(at(now), user.value()).update();
        String raw = Tokens.random();
        jdbc.sql("insert into one_time_login_link (token_hash, org_id, user_id, incident_id, created_at, expires_at) "
                + "values (?,?,?,?,?,?)")
                .params(Tokens.hash(raw), org.value(), user.value(), incident.map(i -> i.value()).orElse(null), at(now),
                        at(now.plus(TTL))).update();
        return raw;
    }

    public URI linkFor(String rawToken) {
        return URI.create(baseUrl + "/api/v1/auth/login-link/" + rawToken);
    }

    /** Issues a link and emails it. Used when a person is paged and has no account yet, and when they ask for one. */
    public void issueAndSend(UserRecord user, Optional<IncidentId> incident) {
        URI link = linkFor(issue(user.orgId(), user.id(), incident));
        try {
            emails.sendLoginLink(user.orgId(), user.id(), user.email(), link, incident.orElse(null));
        } catch (RuntimeException e) {
            log.warn("Login link email for user {} failed; the person can ask for another", user.id().value(), e);
        }
    }

    /** Sends a link only to an ACTIVE PAGED_PROVISIONAL Viewer. Always returns normally: it never says who exists. */
    public void request(String email, String clientKey) {
        String key = clientKey + "|" + (email == null ? "" : email.strip().toLowerCase());
        if (!limiter.tryAcquire(key)) {
            throw new RateLimitedException("Too many requests. Try again later.");
        }
        users.findByEmail(email == null ? "" : email).filter(OneTimeLoginLinkService::eligible)
                .ifPresent(u -> issueAndSend(u, Optional.empty()));
    }

    /** Uses the link once and starts a session. Every failure is the same 401. */
    public SignedIn signIn(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw invalid();
        }
        String hash = Tokens.hash(rawToken);
        Instant now = Instant.now(clock);
        int used = jdbc.sql("update one_time_login_link set used_at = ? where token_hash = ? and used_at is null and expires_at > ?")
                .params(at(now), hash, at(now)).update();
        if (used != 1) { // unknown, used, expired or lost a race: one caller wins
            throw invalid();
        }
        var link = jdbc.sql("select org_id, user_id, incident_id from one_time_login_link where token_hash = ?").params(hash)
                .query((rs, n) -> new Object[] {new OrgId(rs.getObject("org_id", UUID.class)),
                        new UserId(rs.getObject("user_id", UUID.class)), rs.getObject("incident_id", UUID.class)})
                .single();
        OrgId org = (OrgId) link[0];
        UserId user = (UserId) link[1];
        UserRecord u = users.find(org, user).filter(OneTimeLoginLinkService::eligible).orElseThrow(OneTimeLoginLinkService::invalid);
        Optional<IncidentId> incident = Optional.ofNullable((UUID) link[2]).map(IncidentId::new);
        return new SignedIn(sessions.create(org, u.id(), false), incident);
    }

    private static boolean eligible(UserRecord u) {
        return u.status() == UserStatus.ACTIVE && u.source() == UserSource.PAGED_PROVISIONAL && u.role() == OrgRole.VIEWER;
    }

    private static UnauthorizedException invalid() {
        return UnauthorizedException.withCode(INVALID_LINK, "This link is not valid or has expired");
    }
}
