package com.firebreak.people.testsupport;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.internal.port.PagedParticipationPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Spy for admin paged participation; provisioning creates a Viewer in the fake directory, once per email. */
public class FakePagedParticipation implements PagedParticipationPort {

    public record Grant(OrgId org, UserId user, IncidentId incident, Instant at) {
    }

    public final List<String> provisioned = new CopyOnWriteArrayList<>();
    public final List<Grant> grants = new CopyOnWriteArrayList<>();
    public final List<Grant> ended = new CopyOnWriteArrayList<>();
    public volatile boolean failProvision;
    private final Map<String, UserId> byEmail = new ConcurrentHashMap<>();
    private final FakeDirectory directory;

    public FakePagedParticipation(FakeDirectory directory) {
        this.directory = directory;
    }

    @Override
    public UserId provisionPagedUser(OrgId org, String email, String name, IncidentId incident) {
        if (failProvision) {
            throw new IllegalStateException("admin is down");
        }
        return byEmail.computeIfAbsent(org.value() + email.toLowerCase(), k -> {
            provisioned.add(email);
            UserId id = new UserId(UUID.randomUUID());
            directory.addUser(org, id, name, email, OrgRole.VIEWER, true);
            return id;
        });
    }

    @Override
    public void grantPagedParticipation(OrgId org, UserId user, IncidentId incident, Instant pagedAt) {
        grants.add(new Grant(org, user, incident, pagedAt));
    }

    @Override
    public void endPagedParticipation(OrgId org, UserId user, IncidentId incident) {
        ended.add(new Grant(org, user, incident, null));
    }
}
