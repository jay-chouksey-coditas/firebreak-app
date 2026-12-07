package com.firebreak.people.internal.paging;

import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import com.firebreak.people.api.PageId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One-tap acknowledgement tokens (FR-PPL-04): HMAC-SHA256 over page, recipient and expiry, valid 24 h. Without a configured
 * secret a random one is generated per start, so links of a previous run stop working rather than being forgeable.
 */
@Component
public class AckTokenService {

    public static final Duration VALIDITY = Duration.ofHours(24);

    /** What a verified token says. */
    public record Claims(PageId page, UserId user, Instant expires) {
    }

    /** The token is well formed and correctly signed but past its expiry (answered as 410 by the web layer). */
    public static class Expired extends RuntimeException {
        public Expired() {
            super("The acknowledgement link has expired");
        }
    }

    private final byte[] secret;
    private final Clock clock;

    private final String baseUrl;

    public AckTokenService(@Value("${firebreak.people.ack-secret:}") String configured,
            @Value("${firebreak.public-base-url:http://localhost:8080}") String baseUrl, Clock clock) {
        this.clock = clock;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        if (configured == null || configured.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        } else {
            this.secret = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    /** The one-tap link a direct channel puts into its message for one recipient. */
    public com.firebreak.people.api.spi.AckLink link(PageId page, UserId user) {
        String token = issue(page, user);
        return new com.firebreak.people.api.spi.AckLink(baseUrl + "/api/v1/pages/" + page.value() + "/ack?token=" + token, token);
    }

    public String issue(PageId page, UserId user) {
        long expires = clock.instant().plus(VALIDITY).getEpochSecond();
        String payload = page.value() + "|" + user.value() + "|" + expires;
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return body + "." + sign(body);
    }

    /** @throws UnauthorizedException when malformed or not signed by us; @throws Expired after the expiry */
    public Claims verify(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("Missing acknowledgement token");
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot == token.length() - 1) {
            throw new UnauthorizedException("Invalid acknowledgement token");
        }
        String body = token.substring(0, dot);
        String given = token.substring(dot + 1);
        if (!MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw new UnauthorizedException("Invalid acknowledgement token");
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8).split("[|]");
            Claims claims = new Claims(new PageId(UUID.fromString(parts[0])), new UserId(UUID.fromString(parts[1])),
                    Instant.ofEpochSecond(Long.parseLong(parts[2])));
            if (clock.instant().isAfter(claims.expires())) {
                throw new Expired();
            }
            return claims;
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            throw new UnauthorizedException("Invalid acknowledgement token");
        }
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
