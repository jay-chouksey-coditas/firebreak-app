package com.firebreak.admin.internal.paged;

import com.firebreak.admin.api.GrantResult;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.PagedParticipation;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.events.SeatlessParticipationRecorded;
import com.firebreak.admin.api.spi.AdminNotice;
import com.firebreak.admin.api.spi.AdminNotifier;
import com.firebreak.admin.internal.access.GrantLookup;
import com.firebreak.admin.internal.auth.OneTimeLoginLinkService;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Lets a person without a paid seat act in the one incident they were paged into (FR-ADM-06). Nothing here counts
 * seats or looks at the plan: seat rules never lock anyone out of an active incident (S5, S7, D7). The person's
 * row is locked while a grant is decided, so parallel grants for one person are one decision (idempotency, and
 * exactly one "first of the month").
 */
@Service
public class PagedParticipationImpl implements PagedParticipation, GrantLookup {

    public static final String USER_NOT_ELIGIBLE = "USER_NOT_ELIGIBLE";

    private static final Logger log = LoggerFactory.getLogger(PagedParticipationImpl.class);
    private static final Actor ACTOR = new Actor.SystemActor("paged-participation");

    private final JdbcClient jdbc;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final OrgService orgs;
    private final UserService users;
    private final OneTimeLoginLinkService links;
    private final AdminNotifier notifier;

    PagedParticipationImpl(JdbcClient jdbc, TransactionOperations tx, ApplicationEventPublisher events, Clock clock,
            OrgService orgs, UserService users, OneTimeLoginLinkService links, AdminNotifier notifier) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.orgs = orgs;
        this.users = users;
        this.links = links;
        this.notifier = notifier;
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private record Outcome(GrantResult result, boolean notifyAdmins) {}

    @Override
    public GrantResult grantPagedParticipation(OrgId org, UserId user, IncidentId incident, Instant pagedAt) {
        ZoneId zone = orgs.get(org).timeZone();
        Outcome out = tx.execute(status -> {
            var person = jdbc.sql("select org_role, status from app_user where id = ? and org_id = ? for update")
                    .params(user.value(), org.value())
                    .query((rs, n) -> new String[] {rs.getString("org_role"), rs.getString("status")}).optional()
                    .orElseThrow(() -> new NotFoundException("User not found"));
            UserStatus st = UserStatus.valueOf(person[1]);
            if (st == UserStatus.DEACTIVATED || st == UserStatus.ANONYMISED) {
                throw ConflictException.withCode(USER_NOT_ELIGIBLE, "This person is " + st + " and cannot be paged in.");
            }
            OrgRole role = OrgRole.valueOf(person[0]);
            if (role == OrgRole.ADMIN || role == OrgRole.RESPONDER) {
                return new Outcome(GrantResult.NOT_NEEDED, false);
            }
            var existing = jdbc.sql("select status from paged_grant where org_id = ? and user_id = ? and incident_id = ?")
                    .params(org.value(), user.value(), incident.value()).query(String.class).optional();
            if (existing.isPresent() && existing.get().equals("OPEN")) {
                return new Outcome(GrantResult.ALREADY_GRANTED, false);
            }
            String month = AdminNoticePolicy.bucket(pagedAt, zone).toString();
            boolean first = jdbc.sql("select count(*) from paged_notice_month where org_id = ? and user_id = ? and month_key = ?")
                    .params(org.value(), user.value(), month).query(Integer.class).single() == 0;
            boolean notify = AdminNoticePolicy.shouldNotify(first);
            if (first) {
                jdbc.sql("insert into paged_notice_month (org_id, user_id, month_key) values (?,?,?)")
                        .params(org.value(), user.value(), month).update();
            }
            if (existing.isPresent()) { // ended before: a new page opens it again (G-27)
                jdbc.sql("update paged_grant set status = 'OPEN', ended_at = null, granted_at = ?, admin_notified = ?, "
                        + "notice_status = 'NEW' where org_id = ? and user_id = ? and incident_id = ?")
                        .params(at(pagedAt), notify, org.value(), user.value(), incident.value()).update();
            } else {
                jdbc.sql("insert into paged_grant (id, org_id, user_id, incident_id, status, notice_status, admin_notified, "
                        + "granted_at) values (?,?,?,?,?,?,?,?)")
                        .params(UUID.randomUUID(), org.value(), user.value(), incident.value(), "OPEN", "NEW", notify,
                                at(pagedAt)).update();
            }
            Instant now = Instant.now(clock);
            events.publishEvent(new SeatlessParticipationRecorded(UUID.randomUUID(), org, now, user, incident, pagedAt, notify));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), org, ACTOR, "PagedGrant", user.value() + "/" + incident.value(),
                    AuditEvent.Action.CREATED, null, "{\"incidentId\":\"" + incident.value() + "\",\"status\":\"OPEN\"}", now));
            return new Outcome(GrantResult.GRANTED, notify);
        });
        if (out.notifyAdmins()) {
            notifyAdmins(org, user, incident);
        }
        return out.result();
    }

    /** After commit, and never fails the grant: the person can already act (NFR-02). */
    private void notifyAdmins(OrgId org, UserId user, IncidentId incident) {
        try {
            notifier.notifyAdmins(org, new AdminNotice(AdminNotice.Kind.SEATLESS_DIGEST,
                    "Someone without a paid seat joined an incident",
                    List.of("user " + user.value(), "incident " + incident.value())));
        } catch (RuntimeException e) {
            log.warn("Admin notice for paged user {} in org {} failed", user.value(), org.value(), e);
        }
    }

    @Override
    public void endPagedParticipation(OrgId org, UserId user, IncidentId incident) {
        tx.executeWithoutResult(status -> {
            int ended = jdbc.sql("update paged_grant set status = 'ENDED', ended_at = ? where org_id = ? and user_id = ? "
                    + "and incident_id = ? and status = 'OPEN'")
                    .params(at(Instant.now(clock)), org.value(), user.value(), incident.value()).update();
            if (ended == 1) {
                events.publishEvent(new AuditEvent(UUID.randomUUID(), org, ACTOR, "PagedGrant",
                        user.value() + "/" + incident.value(), AuditEvent.Action.UPDATED,
                        "{\"status\":\"OPEN\"}", "{\"status\":\"ENDED\"}", Instant.now(clock)));
            }
        });
    }

    @Override
    public UserId provisionPagedUser(OrgId org, String email, String displayName, IncidentId incident) {
        UserService.Provisioned p = users.provisionPaged(org, email, displayName);
        if (p.created()) {
            links.issueAndSend(p.user(), Optional.ofNullable(incident));
        }
        return p.user().id();
    }

    @Override
    public boolean hasOpenGrant(OrgId org, UserId user, IncidentId incident) {
        return jdbc.sql("select count(*) from paged_grant where org_id = ? and user_id = ? and incident_id = ? and status = 'OPEN'")
                .params(org.value(), user.value(), incident.value()).query(Integer.class).single() > 0;
    }
}
