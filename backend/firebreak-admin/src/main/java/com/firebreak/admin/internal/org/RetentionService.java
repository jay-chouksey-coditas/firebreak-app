package com.firebreak.admin.internal.org;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.admin.api.events.RetentionPolicyChanged;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/** Reads and changes the retention policy. Admin stores the policy; other modules purge their own data (NFR-11). */
@Service
public class RetentionService {

    public static final String PLAN_REQUIRED = "PLAN_REQUIRED";

    private final OrgRepository orgs;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;

    RetentionService(OrgRepository orgs, TransactionOperations tx, ApplicationEventPublisher events, Clock clock,
            JsonMapper json) {
        this.orgs = orgs;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
    }

    /** The stored policy, i.e. what the admin chose (the page shows this; see Organisation#effectiveRetention). */
    public RetentionPolicy get(OrgId org) {
        return orgs.find(org).orElseThrow(() -> new NotFoundException("Organisation not found")).retention();
    }

    /**
     * @param incidentDataRetentionDays days to keep incident data, or null for indefinitely
     * @throws ValidationException audit below 365 days, or incident days below 1
     * @throws ForbiddenException  code {@value #PLAN_REQUIRED}: audit above 365 days on the FREE plan
     */
    public RetentionPolicy put(OrgId org, Actor actor, Integer incidentDataRetentionDays, int auditRetentionDays) {
        if (auditRetentionDays < RetentionPolicy.MIN_AUDIT_RETENTION_DAYS) {
            throw new ValidationException("Invalid retention",
                    List.of("auditRetentionDays must be at least " + RetentionPolicy.MIN_AUDIT_RETENTION_DAYS));
        }
        if (incidentDataRetentionDays != null && incidentDataRetentionDays < 1) {
            throw new ValidationException("Invalid retention",
                    List.of("incidentDataRetentionDays must be at least 1, or null for indefinitely"));
        }
        RetentionPolicy requested = new RetentionPolicy(incidentDataRetentionDays, auditRetentionDays);
        return tx.execute(status -> {
            Organisation o = orgs.findForUpdate(org).orElseThrow(() -> new NotFoundException("Organisation not found"));
            if (o.plan() == Plan.FREE && auditRetentionDays > RetentionPolicy.MIN_AUDIT_RETENTION_DAYS) {
                throw ForbiddenException.withCode(PLAN_REQUIRED,
                        "Keeping audit entries longer than 365 days needs the Paid plan");
            }
            if (requested.equals(o.retention())) {
                return o.retention();
            }
            orgs.updateRetention(org, requested);
            Instant now = Instant.now(clock);
            events.publishEvent(new RetentionPolicyChanged(UUID.randomUUID(), org, now, incidentDataRetentionDays,
                    auditRetentionDays));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), org, actor, "RetentionPolicy",
                    org.value().toString(), AuditEvent.Action.UPDATED, snapshot(o.retention()), snapshot(requested), now));
            return requested;
        });
    }

    private String snapshot(RetentionPolicy p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("incidentDataRetentionDays", p.incidentDataRetentionDays());
        m.put("auditRetentionDays", p.auditRetentionDays());
        return json.writeValueAsString(m);
    }
}
