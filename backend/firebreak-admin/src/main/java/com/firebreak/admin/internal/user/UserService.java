package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SeatLimitKind;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.admin.api.events.OrgRoleChanged;
import com.firebreak.admin.api.events.SeatThresholdReached;
import com.firebreak.admin.api.events.UserCreated;
import com.firebreak.admin.api.events.UserDeactivated;
import com.firebreak.admin.api.events.UserReactivated;
import com.firebreak.admin.api.events.UserUpdated;
import com.firebreak.admin.api.spi.AuthEmailSender;
import com.firebreak.admin.api.spi.BillingProvider;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.admin.internal.org.Organisation;
import com.firebreak.admin.internal.seat.SeatCounts;
import com.firebreak.admin.internal.seat.SeatDecision;
import com.firebreak.admin.internal.seat.SeatPolicy;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Users and their seats: invite, role change, deactivate, reactivate, profile, listing. Every change to an
 * organisation's users runs under that organisation's row lock, so the seat limit and the last-Admin rule hold
 * under concurrent requests. Billing and email calls run after the transaction commits and never fail the request.
 */
@Service
public class UserService {

    public static final String SEAT_LIMIT_FREE = "SEAT_LIMIT_FREE";
    public static final String SEAT_WARNING_PURCHASED = "SEAT_WARNING_PURCHASED";
    public static final String LAST_ADMIN = "LAST_ADMIN";
    public static final String EMAIL_TAKEN = "EMAIL_TAKEN";
    public static final String INVALID_STATE = "INVALID_USER_STATE";

    /** Not specified in the docs (gap G-05): chosen here. */
    public static final int MAX_NAME_LENGTH = 100;
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    /** Profile fields an admin or the user may change; a null field is left as is. */
    public record ProfileUpdate(String name, List<ContactMethod> contactMethods, Map<ExternalIdType, String> externalIds) {}

    public record UserPage(List<UserSummary> items, String nextCursor) {}

    /** The seats page: plan, seats used, the limit that applies, and the count per role (Viewers are free). */
    public record SeatSummary(Plan plan, int used, Integer limit, Integer purchased, Map<OrgRole, Integer> byRole) {}

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserRepository users;
    private final TeamRepository teams;
    private final OrgService orgs;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;
    private final AuthEmailSender emails;
    private final BillingProvider billing;
    private final InviteLinks links;

    UserService(UserRepository users, TeamRepository teams, OrgService orgs, TransactionOperations tx, ApplicationEventPublisher events,
            Clock clock, JsonMapper json, AuthEmailSender emails, BillingProvider billing, InviteLinks links) {
        this.users = users;
        this.teams = teams;
        this.orgs = orgs;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
        this.emails = emails;
        this.billing = billing;
        this.links = links;
    }

    // ------------------------------------------------------------------ sign-up

    /**
     * Creates a FREE organisation with its creator as the first ACTIVE Admin holding one seat. The password is
     * set by local login (ADM-T10). A taken email stops everything: no organisation is created.
     */
    public UserRecord signUp(String orgName, String userName, String email) {
        String name = validName(userName);
        String mail = validEmail(email);
        return tx.execute(status -> {
            if (users.findByEmail(mail).isPresent()) {
                throw emailTaken();
            }
            UserId id = new UserId(UUID.randomUUID());
            Organisation org = orgs.create(orgName, new Actor.UserActor(id));
            Instant now = Instant.now(clock);
            UserRecord u = new UserRecord(id, org.id(), name, mail, OrgRole.ADMIN, UserStatus.ACTIVE, UserSource.MANUAL,
                    null, now, List.of(), Map.of());
            insertUser(u);
            users.openSeat(org.id(), id, OrgRole.ADMIN, now);
            publishCreated(u, new Actor.UserActor(id), now);
            return u;
        });
    }

    // ------------------------------------------------------------------ invite

    /**
     * Invites a user. A PAGED_PROVISIONAL user of this organisation with the same email is reused instead of
     * duplicated (S12): their role changes and the seat rules apply.
     */
    public UserRecord invite(OrgId org, Actor actor, String rawName, String rawEmail, OrgRole role,
            boolean acknowledgeSeatWarning) {
        String name = validName(rawName);
        String email = validEmail(rawEmail);
        if (role == null) {
            throw new ValidationException("Invalid user", List.of("orgRole is required"));
        }
        Effects fx = new Effects();
        UserRecord result = tx.execute(status -> {
            Organisation o = orgs.lock(org);
            var existing = users.findByEmail(email);
            if (existing.isPresent()) {
                UserRecord e = existing.get();
                boolean reusable = e.orgId().equals(org) && e.source() == UserSource.PAGED_PROVISIONAL
                        && e.status() == UserStatus.ACTIVE;
                if (!reusable) {
                    throw emailTaken(); // same answer for this org and for another one: no leakage
                }
                return applyRole(o, actor, e, role, acknowledgeSeatWarning, fx);
            }
            int add = isPaid(role) ? 1 : 0;
            int quantity = checkSeat(o, add, acknowledgeSeatWarning);
            Instant now = Instant.now(clock);
            UserRecord u = new UserRecord(new UserId(UUID.randomUUID()), org, name, email, role, UserStatus.INVITED,
                    UserSource.MANUAL, null, now, List.of(), Map.of());
            insertUser(u);
            users.openSeat(org, u.id(), role, now);
            publishCreated(u, actor, now);
            fx.afterSeatChange(o, add, quantity);
            fx.invite = u;
            return u;
        });
        runEffects(fx);
        return result;
    }

    /** A provisioning outcome: the user, and whether this call created them. */
    public record Provisioned(UserRecord user, boolean created) {}

    /**
     * Returns the user with this email in this organisation, or creates an ACTIVE VIEWER with source PAGED_PROVISIONAL
     * and no password (A7, S12). Idempotent per (org, email); the organisation lock makes parallel calls one decision.
     * A blank name falls back to the part of the email before the at sign (G-29). A DEACTIVATED or ANONYMISED user, or
     * an email that belongs to another organisation, is refused rather than revived or revealed (G-28).
     */
    public Provisioned provisionPaged(OrgId org, String rawEmail, String rawName) {
        String email = validEmail(rawEmail);
        String name = rawName == null || rawName.isBlank() ? email.substring(0, email.indexOf('@')) : rawName;
        String shown = validName(name.codePointCount(0, name.length()) > MAX_NAME_LENGTH
                ? name.substring(0, MAX_NAME_LENGTH) : name);
        return tx.execute(status -> {
            orgs.lock(org);
            var existing = users.findByEmail(email);
            if (existing.isPresent()) {
                UserRecord e = existing.get();
                if (!e.orgId().equals(org)) {
                    throw emailTaken();
                }
                if (e.status() == UserStatus.DEACTIVATED || e.status() == UserStatus.ANONYMISED) {
                    throw invalidState("This person is " + e.status() + " and cannot be paged in.");
                }
                return new Provisioned(e, false);
            }
            Instant now = Instant.now(clock);
            UserRecord u = new UserRecord(new UserId(UUID.randomUUID()), org, shown, email, OrgRole.VIEWER,
                    UserStatus.ACTIVE, UserSource.PAGED_PROVISIONAL, null, now, List.of(), Map.of());
            insertUser(u);
            users.openSeat(org, u.id(), OrgRole.VIEWER, now); // a Viewer seat is free and unlimited
            publishCreated(u, new Actor.SystemActor("paged-participation"), now);
            return new Provisioned(u, true);
        });
    }

    /** INVITED to ACTIVE once the invitee has accepted (the password step belongs to login, ADM-T10). */
    public UserRecord acceptInvite(OrgId org, UserId id) {
        return tx.execute(status -> {
            orgs.lock(org);
            UserRecord u = load(org, id);
            if (u.status() != UserStatus.INVITED) {
                throw invalidState("Only an invited user can accept an invite");
            }
            users.updateStatus(id, UserStatus.ACTIVE);
            UserRecord after = load(org, id);
            publishAudit(org, new Actor.UserActor(id), id, AuditEvent.Action.UPDATED, u, after, Instant.now(clock));
            return after;
        });
    }

    // ------------------------------------------------------------------ role

    public UserRecord changeRole(OrgId org, Actor actor, UserId id, OrgRole role, boolean acknowledgeSeatWarning) {
        if (role == null) {
            throw new ValidationException("Invalid role", List.of("orgRole is required"));
        }
        Effects fx = new Effects();
        UserRecord result = tx.execute(status -> {
            Organisation o = orgs.lock(org);
            return applyRole(o, actor, load(org, id), role, acknowledgeSeatWarning, fx);
        });
        runEffects(fx);
        return result;
    }

    private UserRecord applyRole(Organisation o, Actor actor, UserRecord u, OrgRole role, boolean ack, Effects fx) {
        if (!u.holdsSeat() && u.status() != UserStatus.ACTIVE) {
            throw invalidState("Role of a " + u.status() + " user cannot change");
        }
        if (u.role() == role) {
            return u;
        }
        if (u.role() == OrgRole.ADMIN && u.status() == UserStatus.ACTIVE && role != OrgRole.ADMIN) {
            requireAnotherActiveAdmin(o.id());
        }
        int add = !isPaid(u.role()) && isPaid(role) ? 1 : 0;
        int quantity = checkSeat(o, add, ack);
        Instant now = Instant.now(clock);
        users.updateRole(u.id(), role);
        users.closeSeat(u.id(), now);
        users.openSeat(o.id(), u.id(), role, now);
        UserRecord after = load(o.id(), u.id());
        events.publishEvent(new OrgRoleChanged(UUID.randomUUID(), o.id(), now, u.id(), u.role(), role, actor));
        publishAudit(o.id(), actor, u.id(), AuditEvent.Action.UPDATED, u, after, now);
        fx.afterSeatChange(o, add, quantity);
        return after;
    }

    // ------------------------------------------------------------------ deactivate / reactivate

    public UserRecord deactivate(OrgId org, Actor actor, UserId id) {
        return tx.execute(status -> {
            Organisation o = orgs.lock(org);
            UserRecord u = load(org, id);
            if (!u.holdsSeat()) {
                throw invalidState("User is already " + u.status());
            }
            if (u.role() == OrgRole.ADMIN && u.status() == UserStatus.ACTIVE) {
                requireAnotherActiveAdmin(org);
            }
            Instant now = Instant.now(clock);
            users.updateStatus(id, UserStatus.DEACTIVATED);
            users.closeSeat(id, now); // the seat is free at once (S8)
            UserRecord after = load(org, id);
            events.publishEvent(new UserDeactivated(UUID.randomUUID(), org, now, id));
            publishAudit(org, actor, id, AuditEvent.Action.UPDATED, u, after, now);
            return after;
        });
    }

    public UserRecord reactivate(OrgId org, Actor actor, UserId id, boolean acknowledgeSeatWarning) {
        Effects fx = new Effects();
        UserRecord result = tx.execute(status -> {
            Organisation o = orgs.lock(org);
            UserRecord u = load(org, id);
            if (u.status() != UserStatus.DEACTIVATED) {
                throw invalidState("Only a deactivated user can be reactivated");
            }
            int add = isPaid(u.role()) ? 1 : 0;
            int quantity = checkSeat(o, add, acknowledgeSeatWarning);
            Instant now = Instant.now(clock);
            users.updateStatus(id, UserStatus.ACTIVE);
            users.openSeat(org, id, u.role(), now);
            UserRecord after = load(org, id);
            events.publishEvent(new UserReactivated(UUID.randomUUID(), org, now, id));
            publishAudit(org, actor, id, AuditEvent.Action.UPDATED, u, after, now);
            fx.afterSeatChange(o, add, quantity);
            return after;
        });
        runEffects(fx);
        return result;
    }

    // ------------------------------------------------------------------ profile

    public UserRecord updateProfile(OrgId org, Actor actor, UserId id, ProfileUpdate change) {
        String newName = change.name() == null ? null : validName(change.name());
        if (change.contactMethods() != null) {
            ContactMethodValidator.validate(change.contactMethods());
        }
        Map<ExternalIdType, String> newIds = change.externalIds() == null ? null : validIds(change.externalIds());
        return tx.execute(status -> {
            orgs.lock(org);
            UserRecord u = load(org, id);
            if (u.status() == UserStatus.ANONYMISED) {
                throw invalidState("An anonymised user cannot be edited");
            }
            boolean nameChanged = newName != null && !newName.equals(u.name());
            boolean contactsChanged = change.contactMethods() != null && !change.contactMethods().equals(u.contactMethods());
            boolean idsChanged = newIds != null && !newIds.equals(u.externalIds());
            if (!nameChanged && !contactsChanged && !idsChanged) {
                return u;
            }
            if (nameChanged) {
                users.updateName(id, newName);
            }
            if (contactsChanged) {
                users.replaceContacts(id, change.contactMethods());
            }
            if (idsChanged) {
                users.replaceExternalIds(id, newIds);
            }
            UserRecord after = load(org, id);
            Instant now = Instant.now(clock);
            events.publishEvent(new UserUpdated(UUID.randomUUID(), org, now, id, after.name(), contactsChanged));
            publishAudit(org, actor, id, AuditEvent.Action.UPDATED, u, after, now);
            return after;
        });
    }

    /**
     * Sets or clears the user's primary team (H2): the default team for follow-up actions they own. It must be a
     * non-archived team of this organisation that the user belongs to.
     */
    public UserRecord setPrimaryTeam(OrgId org, Actor actor, UserId id, TeamId team) {
        return tx.execute(status -> {
            orgs.lock(org);
            UserRecord u = load(org, id);
            if (u.status() == UserStatus.ANONYMISED) {
                throw invalidState("An anonymised user cannot be edited");
            }
            if (team != null && !u.teamIds().contains(team)) {
                // covers unknown teams, archived teams, other organisations' teams and teams the user is not in
                throw new ValidationException("Invalid primary team", List.of("primaryTeamId must be one of the user's teams"));
            }
            if (java.util.Objects.equals(u.primaryTeamId(), team)) {
                return u;
            }
            users.updatePrimaryTeam(id, team);
            UserRecord after = load(org, id);
            Instant now = Instant.now(clock);
            events.publishEvent(new UserUpdated(UUID.randomUUID(), org, now, id, after.name(), false));
            publishAudit(org, actor, id, AuditEvent.Action.UPDATED, u, after, now);
            return after;
        });
    }

    // ------------------------------------------------------------------ queries

    public UserRecord get(OrgId org, UserId id) {
        return load(org, id);
    }

    /** Login lookup: the user with this email in any organisation (one org per user, B3). */
    public java.util.Optional<UserRecord> findByEmail(String email) {
        return email == null || email.isBlank() ? java.util.Optional.empty() : users.findByEmail(email);
    }

    public java.util.Optional<UserRecord> find(OrgId org, UserId id) {
        return users.find(org, id);
    }

    public UserPage list(OrgId org, String query, OrgRole role, UserStatus status, String cursorToken, Integer requested) {
        return list(org, query, role, status, null, cursorToken, requested);
    }

    /** As above, optionally limited to the members of one team. */
    public UserPage list(OrgId org, String query, OrgRole role, UserStatus status, TeamId team, String cursorToken,
            Integer requested) {
        int size = requested == null ? DEFAULT_PAGE_SIZE : requested;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ValidationException("Invalid page size", List.of("size must be between 1 and " + MAX_PAGE_SIZE));
        }
        UserRepository.Cursor cursor = decodeCursor(cursorToken);
        List<UserRecord> rows = users.page(org, new UserRepository.Filter(query, role, status, team), cursor, size + 1);
        boolean more = rows.size() > size;
        List<UserRecord> page = more ? rows.subList(0, size) : rows;
        String next = more ? encodeCursor(page.get(page.size() - 1)) : null;
        return new UserPage(page.stream().map(UserRecord::toSummary).toList(), next);
    }

    public SeatSummary seats(OrgId org) {
        Organisation o = orgs.get(org);
        SeatCounts c = counts(org);
        long viewers = users.count(org, UserStatus.ACTIVE, OrgRole.VIEWER) + users.count(org, UserStatus.INVITED, OrgRole.VIEWER);
        Map<OrgRole, Integer> byRole = new EnumMap<>(OrgRole.class);
        byRole.put(OrgRole.ADMIN, c.admins());
        byRole.put(OrgRole.RESPONDER, c.responders());
        byRole.put(OrgRole.VIEWER, (int) viewers);
        Integer limit = o.plan() == Plan.FREE ? Integer.valueOf(SeatPolicy.FREE_LIMIT) : o.purchasedSeats();
        return new SeatSummary(o.plan(), c.used(), limit, o.purchasedSeats(), byRole);
    }

    /** Open seats of the organisation, oldest first: who holds which seat now. */
    public List<UserRepository.SeatRow> openSeats(OrgId org) {
        return users.openSeats(org);
    }

    /** Every seat the user has held, oldest first; only the latest can be open. */
    public List<UserRepository.SeatRow> seatHistory(UserId id) {
        return users.seatHistory(id);
    }

    // ------------------------------------------------------------------ seat rules

    private SeatCounts counts(OrgId org) {
        int admins = (int) (users.count(org, UserStatus.ACTIVE, OrgRole.ADMIN) + users.count(org, UserStatus.INVITED, OrgRole.ADMIN));
        int responders = (int) (users.count(org, UserStatus.ACTIVE, OrgRole.RESPONDER) + users.count(org, UserStatus.INVITED, OrgRole.RESPONDER));
        return new SeatCounts(admins, responders);
    }

    /**
     * Applies S3 and S4 to a change that needs {@code add} more paid seats.
     *
     * @return the seat quantity to ask billing for, or 0 if no request is needed
     */
    private int checkSeat(Organisation o, int add, boolean acknowledged) {
        SeatCounts current = counts(o.id());
        SeatDecision d = SeatPolicy.evaluate(o.plan(), o.purchasedSeats(), current, add);
        return switch (d) {
            case ALLOW -> 0;
            case REJECT_FREE_LIMIT -> throw ConflictException.withCode(SEAT_LIMIT_FREE,
                    "The Free plan includes " + SeatPolicy.FREE_LIMIT + " seats. Upgrade to add more.");
            case WARN_PURCHASED -> {
                if (!acknowledged) {
                    throw ConflictException.withCode(SEAT_WARNING_PURCHASED,
                            "This goes beyond your purchased seats. Confirm to add a seat to your subscription.");
                }
                yield current.used() + add;
            }
        };
    }

    private void requireAnotherActiveAdmin(OrgId org) {
        if (SeatPolicy.isLastAdmin(users.count(org, UserStatus.ACTIVE, OrgRole.ADMIN))) {
            throw ConflictException.withCode(LAST_ADMIN, "An organisation needs at least one active Admin.");
        }
    }

    private static boolean isPaid(OrgRole role) {
        return role == OrgRole.ADMIN || role == OrgRole.RESPONDER;
    }

    // ------------------------------------------------------------------ effects after commit

    /** Things to do once the transaction has committed. Failures are logged and never fail the request. */
    private final class Effects {
        UserRecord invite;
        Integer seatQuantity;

        void afterSeatChange(Organisation o, int add, int quantity) {
            if (quantity > 0) {
                seatQuantity = quantity;
                billingOrg = o.id();
            }
            if (add > 0) {
                SeatCounts after = counts(o.id());
                int limit = o.plan() == Plan.FREE ? SeatPolicy.FREE_LIMIT : o.purchasedSeats();
                if (after.used() == limit) {
                    SeatLimitKind kind = o.plan() == Plan.FREE ? SeatLimitKind.FREE_LIMIT : SeatLimitKind.PURCHASED;
                    SeatThresholdReached ev = new SeatThresholdReached(UUID.randomUUID(), o.id(), Instant.now(clock),
                            after.used(), limit, kind);
                    events.publishEvent(ev);
                }
            }
        }

        OrgId billingOrg;
    }

    private void runEffects(Effects fx) {
        Runnable work = () -> {
            if (fx.invite != null) {
                try {
                    emails.sendInvite(fx.invite.orgId(), fx.invite.id(), fx.invite.email(),
                            links.forInvite(fx.invite.orgId(), fx.invite.id()));
                } catch (RuntimeException e) {
                    log.warn("Invite email for user {} failed; it can be resent", fx.invite.id().value(), e);
                }
            }
            if (fx.seatQuantity != null) {
                try {
                    billing.requestSeatQuantity(fx.billingOrg, fx.seatQuantity);
                } catch (RuntimeException e) {
                    log.warn("Seat quantity request for org {} failed; purchased seats are unchanged",
                            fx.billingOrg.value(), e);
                }
            }
        };
        work.run();
    }

    // ------------------------------------------------------------------ helpers

    private UserRecord load(OrgId org, UserId id) {
        return users.find(org, id).orElseThrow(() -> new NotFoundException("User not found"));
    }

    private void insertUser(UserRecord u) {
        try {
            users.insert(u);
        } catch (DuplicateKeyException e) {
            throw emailTaken();
        }
    }

    private static ConflictException emailTaken() {
        return ConflictException.withCode(EMAIL_TAKEN, "A user with this email already exists.");
    }

    private static ConflictException invalidState(String message) {
        return ConflictException.withCode(INVALID_STATE, message);
    }

    private void publishCreated(UserRecord u, Actor actor, Instant now) {
        events.publishEvent(new UserCreated(UUID.randomUUID(), u.orgId(), now, u.id(), u.name(), u.email(), u.role(), u.source()));
        publishAudit(u.orgId(), actor, u.id(), AuditEvent.Action.CREATED, null, u, now);
    }

    private void publishAudit(OrgId org, Actor actor, UserId id, AuditEvent.Action action, UserRecord before,
            UserRecord after, Instant now) {
        events.publishEvent(new AuditEvent(UUID.randomUUID(), org, actor, "User", id.value().toString(), action,
                before == null ? null : snapshot(before), after == null ? null : snapshot(after), now));
    }

    private String snapshot(UserRecord u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", u.name());
        m.put("email", u.email());
        m.put("orgRole", u.role().name());
        m.put("status", u.status().name());
        m.put("source", u.source().name());
        m.put("primaryTeamId", u.primaryTeamId() == null ? null : u.primaryTeamId().value().toString());
        List<Map<String, Object>> contacts = new ArrayList<>();
        for (ContactMethod c : u.contactMethods()) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("type", c.type().name());
            cm.put("value", c.value());
            cm.put("primary", c.primary());
            contacts.add(cm);
        }
        m.put("contactMethods", contacts);
        return json.writeValueAsString(m);
    }

    static String validName(String raw) {
        String name = raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
        if (name.isEmpty()) {
            throw new ValidationException("Invalid user", List.of("name must not be blank"));
        }
        if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            throw new ValidationException("Invalid user", List.of("name must be at most " + MAX_NAME_LENGTH + " characters"));
        }
        return name;
    }

    static String validEmail(String raw) {
        String email = raw == null ? "" : raw.strip();
        if (!ContactMethodValidator.isEmail(email)) {
            throw new ValidationException("Invalid user", List.of("email must be a valid email address"));
        }
        return email;
    }

    private static Map<ExternalIdType, String> validIds(Map<ExternalIdType, String> ids) {
        Map<ExternalIdType, String> out = new EnumMap<>(ExternalIdType.class);
        ids.forEach((type, value) -> {
            if (value == null || value.isBlank() || value.length() > 255) {
                throw new ValidationException("Invalid external id", List.of("externalIds." + type + " must be 1-255 characters"));
            }
            out.put(type, value.strip());
        });
        return out;
    }

    private static String encodeCursor(UserRecord last) {
        String raw = last.createdAt() + "|" + last.id().value();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static UserRepository.Cursor decodeCursor(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8).split("\\|");
            return new UserRepository.Cursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException e) {
            throw new ValidationException("Invalid cursor", List.of("cursor is not valid"));
        }
    }
}
