package com.firebreak.admin.api;

import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Read access to users and teams. */
public interface Directory {

    Optional<UserSummary> user(OrgId org, UserId id);

    /** Batch lookup, for 5,000-user organisations. */
    List<UserSummary> users(OrgId org, Collection<UserId> ids);

    Optional<UserSummary> findByEmail(OrgId org, String email);

    Optional<UserSummary> findByExternalId(OrgId org, ExternalIdType type, String value);

    /** Used by PIR name matching (FR-DOC-11). */
    Page<UserSummary> search(OrgId org, String text, PageRequest page);

    /** For direct paging (FR-PPL-04). */
    List<ContactMethod> contactMethods(OrgId org, UserId id);

    /** Includes the on-call schedule reference. */
    Optional<TeamSummary> team(OrgId org, TeamId id);

    /** Non-archived teams only; the catalog YAML import resolves owning teams by name. */
    Optional<TeamSummary> findTeamByName(OrgId org, String name);

    List<TeamSummary> teamsOf(OrgId org, UserId user);

    List<UserSummary> membersOf(OrgId org, TeamId team);

    /** Who to page when there is no on-call tool (decision D1): escalation contacts, else leads, else members; ACTIVE only. */
    List<UserSummary> escalationContacts(OrgId org, TeamId team);
}
