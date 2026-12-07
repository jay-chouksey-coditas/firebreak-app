package com.firebreak.admin.internal.org;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.admin.api.events.OrganisationCreated;
import com.firebreak.admin.api.events.OrganisationSettingsChanged;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/** Creates organisations and changes their name and time zone. Plan and seats are changed only by billing sync. */
@Service
public class OrgService {

    /** Not specified in the docs (gap G-05): chosen here and exposed so the API layer can document it. */
    public static final int MAX_NAME_LENGTH = 100;

    /** New organisations start in UTC (a region id, so it passes the same check as any admin-chosen zone). */
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("UTC");

    /** A requested settings change; a null field means "leave as is". Working days cannot be changed (G4). */
    public record SettingsUpdate(String name, String timeZone) {}

    private final OrgRepository orgs;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;

    public OrgService(OrgRepository orgs, TransactionOperations tx, ApplicationEventPublisher events, Clock clock,
            JsonMapper json) {
        this.orgs = orgs;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
    }

    /**
     * Creates a FREE organisation (UTC, default retention). Creating the first Admin user is finished in ADM-T08.
     */
    public Organisation create(String rawName, Actor actor) {
        String name = validName(rawName);
        return tx.execute(status -> {
            Instant now = Instant.now(clock);
            Organisation org = new Organisation(new OrgId(UUID.randomUUID()), name, DEFAULT_ZONE, Plan.FREE, null,
                    RetentionPolicy.defaults(), now);
            orgs.insert(org);
            events.publishEvent(new OrganisationCreated(UUID.randomUUID(), org.id(), now, name, Plan.FREE));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), org.id(), actor, "Organisation",
                    org.id().value().toString(), AuditEvent.Action.CREATED, null, snapshot(org), now));
            return org;
        });
    }

    /**
     * Reads the organisation and locks its row until the surrounding transaction ends. Seat and last-Admin checks
     * take this lock so that concurrent changes in one organisation run one at a time.
     */
    public Organisation lock(OrgId id) {
        return orgs.findForUpdate(id).orElseThrow(() -> new NotFoundException("Organisation not found"));
    }

    public Organisation get(OrgId id) {
        return orgs.find(id).orElseThrow(() -> new NotFoundException("Organisation not found"));
    }

    /** Applies the change. Publishes events only if something actually changed. */
    public Organisation update(OrgId id, Actor actor, SettingsUpdate change) {
        String newName = change.name() == null ? null : validName(change.name());
        ZoneId newZone = change.timeZone() == null ? null : validZone(change.timeZone());
        return tx.execute(status -> {
            Organisation before = orgs.findForUpdate(id).orElseThrow(() -> new NotFoundException("Organisation not found"));
            Set<String> changed = new LinkedHashSet<>();
            if (newName != null && !newName.equals(before.name())) {
                changed.add("name");
            }
            if (newZone != null && !newZone.equals(before.timeZone())) {
                changed.add("timezone");
            }
            if (changed.isEmpty()) {
                return before;
            }
            Organisation after = new Organisation(before.id(), newName != null ? newName : before.name(),
                    newZone != null ? newZone : before.timeZone(), before.plan(), before.purchasedSeats(),
                    before.retention(), before.createdAt());
            orgs.updateSettings(id, after.name(), after.timeZone());
            Instant now = Instant.now(clock);
            events.publishEvent(new OrganisationSettingsChanged(UUID.randomUUID(), id, now, changed));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), id, actor, "Organisation", id.value().toString(),
                    AuditEvent.Action.UPDATED, snapshot(before), snapshot(after), now));
            return after;
        });
    }

    static String validName(String raw) {
        String name = raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
        List<String> problems = new ArrayList<>();
        if (name.isEmpty()) {
            problems.add("name must not be blank");
        } else if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            problems.add("name must be at most " + MAX_NAME_LENGTH + " characters");
        }
        if (!problems.isEmpty()) {
            throw new ValidationException("Invalid organisation name", problems);
        }
        return name;
    }

    static ZoneId validZone(String raw) {
        if (!ZoneId.getAvailableZoneIds().contains(raw)) {
            throw new ValidationException("Invalid time zone", List.of("timezone must be an IANA zone id"));
        }
        return ZoneId.of(raw);
    }

    private String snapshot(Organisation o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", o.name());
        m.put("timezone", o.timeZone().getId());
        m.put("plan", o.plan().name());
        return json.writeValueAsString(m);
    }
}
