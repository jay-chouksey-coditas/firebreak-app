package com.firebreak.admin.support;

import com.firebreak.admin.api.spi.AuthEmailSender;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/** Records outgoing auth emails (invites, password resets, one-time links); can be told to fail. */
public class FakeAuthEmailSender implements AuthEmailSender {

    public enum Kind { INVITE, PASSWORD_RESET, LOGIN_LINK }

    public record Sent(Kind kind, OrgId org, UserId user, String email, URI link, IncidentId incident) {}

    public final List<Sent> sent = new ArrayList<>();
    private RuntimeException failure;

    public void failWith(RuntimeException e) {
        this.failure = e;
    }

    public void reset() {
        sent.clear();
        failure = null;
    }

    private void record(Sent s) {
        if (failure != null) {
            throw failure;
        }
        sent.add(s);
    }

    @Override
    public void sendInvite(OrgId org, UserId user, String email, URI link) {
        record(new Sent(Kind.INVITE, org, user, email, link, null));
    }

    @Override
    public void sendPasswordReset(OrgId org, UserId user, String email, URI link) {
        record(new Sent(Kind.PASSWORD_RESET, org, user, email, link, null));
    }

    @Override
    public void sendLoginLink(OrgId org, UserId user, String email, URI link, IncidentId incident) {
        record(new Sent(Kind.LOGIN_LINK, org, user, email, link, incident));
    }
}
