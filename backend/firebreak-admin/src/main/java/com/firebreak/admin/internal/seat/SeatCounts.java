package com.firebreak.admin.internal.seat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserStatus;
import java.util.Collection;

/**
 * Paid seats in use (S2): ACTIVE and INVITED users with role ADMIN or RESPONDER. Pending invites count, so
 * accepting an invite can never push an organisation over its limit. Viewers, deactivated and anonymised users
 * do not count.
 */
public record SeatCounts(int admins, int responders) {

    /** One user as the seat rules see them. */
    public record Member(OrgRole role, UserStatus status) {}

    public SeatCounts {
        if (admins < 0 || responders < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
    }

    public int used() {
        return admins + responders;
    }

    public static SeatCounts of(Collection<Member> members) {
        int admins = 0;
        int responders = 0;
        for (Member m : members) {
            boolean holdsSeat = m.status() == UserStatus.ACTIVE || m.status() == UserStatus.INVITED;
            if (!holdsSeat) {
                continue;
            }
            if (m.role() == OrgRole.ADMIN) {
                admins++;
            } else if (m.role() == OrgRole.RESPONDER) {
                responders++;
            }
        }
        return new SeatCounts(admins, responders);
    }
}
