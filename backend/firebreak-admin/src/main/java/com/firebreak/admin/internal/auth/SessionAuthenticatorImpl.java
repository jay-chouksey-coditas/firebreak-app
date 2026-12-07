package com.firebreak.admin.internal.auth;

import com.firebreak.admin.api.SessionAuthenticator;
import com.firebreak.admin.api.SessionPrincipal;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** The api-facing view of {@link SessionService}: the user's role and active state are rechecked on every call. */
@Service
class SessionAuthenticatorImpl implements SessionAuthenticator {

    private final SessionService sessions;

    SessionAuthenticatorImpl(SessionService sessions) {
        this.sessions = sessions;
    }

    @Override
    public Optional<SessionPrincipal> authenticate(String rawToken) {
        return sessions.authenticate(rawToken)
                .map(s -> new SessionPrincipal(s.org(), s.user(), s.role(), s.enrolmentOnly()));
    }
}
