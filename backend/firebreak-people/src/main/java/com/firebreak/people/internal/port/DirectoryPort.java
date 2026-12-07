package com.firebreak.people.internal.port;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.spi.OnCallRef;
import java.util.List;
import java.util.Optional;

/** Users and teams, read from admin (specs 9). The only seam to admin.api.Directory. */
public interface DirectoryPort {

    /** A user of that organisation; empty for unknown and other-organisation users. */
    Optional<UserRef> user(OrgId org, UserId id);

    /** Case-insensitive match on email. */
    Optional<UserRef> userByEmail(OrgId org, String email);

    List<ContactMethod> contactMethods(OrgId org, UserId id);

    /** Escalation contacts, else leads, else all ACTIVE members (decision D1). Never contains deactivated users. */
    List<UserRef> escalationContacts(OrgId org, TeamId team);

    /** The on-call reference of a team, when it has one. */
    Optional<OnCallRef> teamOnCallRef(OrgId org, TeamId team);

    boolean teamExists(OrgId org, TeamId team);

    record UserRef(UserId id, String name, String email, boolean active, OrgRole role) {
    }
}
