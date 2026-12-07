package com.firebreak.people.internal.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import com.firebreak.people.api.PageId;
import com.firebreak.people.testsupport.MutableClock;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-ACK-020, 021, 028 and NFR-008: HMAC signed, per page and recipient, valid 24 hours. */
class AckTokenServiceTest {

    MutableClock clock;
    AckTokenService tokens;
    final PageId page = new PageId(UUID.randomUUID());
    final UserId user = new UserId(UUID.randomUUID());

    @BeforeEach
    void setUp() {
        clock = new MutableClock(PeopleFixture.T0);
        tokens = new AckTokenService("a-secret-for-tests", "https://firebreak.test/", clock);
    }

    @Test
    void roundTripCarriesPageUserAndExpiry() {
        AckTokenService.Claims c = tokens.verify(tokens.issue(page, user));
        assertThat(c.page()).isEqualTo(page);
        assertThat(c.user()).isEqualTo(user);
        assertThat(c.expires()).isEqualTo(PeopleFixture.T0.plus(Duration.ofHours(24)));
    }

    @Test
    void linkPointsAtTheAckEndpointOfThePageWithoutADoubleSlash() {
        var link = tokens.link(page, user);
        assertThat(link.url()).isEqualTo("https://firebreak.test/api/v1/pages/" + page.value() + "/ack?token=" + link.token());
        assertThat(tokens.verify(link.token()).page()).isEqualTo(page);
    }

    @Test
    void validUntilTheExpiryAndGoneAfterIt() {
        String token = tokens.issue(page, user);
        clock.advance(Duration.ofHours(23).plusMinutes(59));
        assertThat(tokens.verify(token).page()).isEqualTo(page);
        clock.advance(Duration.ofMinutes(2));
        assertThatThrownBy(() -> tokens.verify(token)).isInstanceOf(AckTokenService.Expired.class);
    }

    @Test
    void tamperedSignatureOrPayloadIsRejected() {
        String token = tokens.issue(page, user);
        int dot = token.indexOf('.');
        String flipped = token.substring(0, dot + 1) + (token.charAt(dot + 1) == 'A' ? 'B' : 'A') + token.substring(dot + 2);
        assertThatThrownBy(() -> tokens.verify(flipped)).isInstanceOf(UnauthorizedException.class);
        String other = tokens.issue(new PageId(UUID.randomUUID()), user);
        String spliced = other.substring(0, other.indexOf('.')) + token.substring(dot);
        assertThatThrownBy(() -> tokens.verify(spliced)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void tokenOfAnotherPageDoesNotVerifyAsThisPage() {
        PageId other = new PageId(UUID.randomUUID());
        assertThat(tokens.verify(tokens.issue(other, user)).page()).isNotEqualTo(page);
    }

    @Test
    void garbageIsUnauthorizedNotAnError() {
        for (String bad : new String[] {null, "", "  ", "abc", ".", "a.", ".b", "a.b.c", "%%%.%%%"}) {
            assertThatThrownBy(() -> tokens.verify(bad)).isInstanceOf(UnauthorizedException.class);
        }
    }

    @Test
    void aDifferentSecretOrARestartWithoutConfiguredSecretInvalidatesTokens() {
        String token = tokens.issue(page, user);
        assertThatThrownBy(() -> new AckTokenService("another-secret", "x", clock).verify(token)).isInstanceOf(UnauthorizedException.class);
        AckTokenService random1 = new AckTokenService("", "x", clock);
        AckTokenService random2 = new AckTokenService(null, "x", clock);
        assertThatThrownBy(() -> random2.verify(random1.issue(page, user))).isInstanceOf(UnauthorizedException.class);
        assertThat(random1.verify(random1.issue(page, user)).user()).isEqualTo(user);
    }
}
