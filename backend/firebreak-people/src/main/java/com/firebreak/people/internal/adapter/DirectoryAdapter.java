package com.firebreak.people.internal.adapter;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.internal.port.DirectoryPort;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** DirectoryPort over admin.api.Directory. */
@Component
class DirectoryAdapter implements DirectoryPort {

    private final Directory directory;

    DirectoryAdapter(Directory directory) {
        this.directory = directory;
    }

    static UserRef ref(UserSummary u) {
        return new UserRef(u.id(), u.name(), u.email(), u.status() == UserStatus.ACTIVE || u.status() == UserStatus.INVITED, u.orgRole());
    }

    @Override
    public Optional<UserRef> user(OrgId org, UserId id) {
        return directory.user(org, id).map(DirectoryAdapter::ref);
    }

    @Override
    public Optional<UserRef> userByEmail(OrgId org, String email) {
        return email == null || email.isBlank() ? Optional.empty() : directory.findByEmail(org, email.trim()).map(DirectoryAdapter::ref);
    }

    @Override
    public List<ContactMethod> contactMethods(OrgId org, UserId id) {
        return directory.contactMethods(org, id);
    }

    @Override
    public List<UserRef> escalationContacts(OrgId org, TeamId team) {
        return directory.escalationContacts(org, team).stream().map(DirectoryAdapter::ref).filter(UserRef::active).toList();
    }

    @Override
    public Optional<OnCallRef> teamOnCallRef(OrgId org, TeamId team) {
        return directory.team(org, team).map(t -> t.onCallScheduleRef()).map(DirectoryAdapter::toRef);
    }

    private static OnCallRef toRef(OnCallScheduleRef r) {
        return new OnCallRef(OnCallTool.valueOf(r.provider().name()), r.externalScheduleId(), null);
    }

    @Override
    public boolean teamExists(OrgId org, TeamId team) {
        return directory.team(org, team).filter(t -> !t.archived()).isPresent();
    }
}
