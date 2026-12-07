package com.firebreak.incident.internal.listeners;

import com.firebreak.admin.api.events.OrganisationCreated;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.internal.persistence.SeverityRepository;
import com.firebreak.incident.internal.persistence.TypeRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Seeds a new organisation (specs 6): SEV1 to SEV4 (SEV1 and SEV2 need a PIR) and the four default incident types.
 * All or nothing in one transaction; an organisation that already has severities or types is left as it is, so a
 * redelivered event never duplicates or overwrites configuration.
 */
@Component
public class OrganisationSeeder {

    private final SeverityRepository severities;
    private final TypeRepository types;
    private final TransactionOperations tx;
    private final Clock clock;

    public OrganisationSeeder(SeverityRepository severities, TypeRepository types, TransactionOperations tx, Clock clock) {
        this.severities = severities;
        this.types = types;
        this.tx = tx;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(OrganisationCreated event) {
        seed(event.orgId());
    }

    /** Seeds the organisation unless it already has configuration. @return true when something was written */
    public boolean seed(OrgId org) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (severities.countAny(org) > 0 || types.countAny(org) > 0) {
                return false;
            }
            Instant now = clock.instant();
            List<SeverityView> defaults = List.of(
                    sev("SEV1", "Critical", 1, "Complete outage or data loss for most customers.", true,
                            "Checkout is down for everyone", "Customer data is exposed"),
                    sev("SEV2", "Major", 2, "Major feature unavailable or badly degraded for many customers.", true,
                            "Search is failing for a whole region"),
                    sev("SEV3", "Moderate", 3, "Partial impact or a workaround exists.", false,
                            "One payment provider times out, others work"),
                    sev("SEV4", "Minor", 4, "Small impact, no urgent customer harm.", false, "A cosmetic bug in the admin UI"));
            for (SeverityView s : defaults) {
                severities.insert(org, s, now);
            }
            for (IncidentTypeView t : List.of(
                    type("Outage", "A service is down or unreachable.", null, Visibility.STANDARD),
                    type("Security", "A security issue or suspected breach.", null, Visibility.RESTRICTED),
                    type("Data loss", "Data is lost, corrupted or wrongly exposed.", null, Visibility.STANDARD),
                    type("Degraded performance", "A service is slow or partly failing.", null, Visibility.STANDARD))) {
                types.insert(org, t, now);
            }
            return true;
        }));
    }

    private static SeverityView sev(String key, String name, int rank, String definition, boolean pir, String... examples) {
        return new SeverityView(new SeverityId(UUID.randomUUID()), key, name, rank, definition, List.of(examples), pir, true);
    }

    private static IncidentTypeView type(String name, String description, SeverityId defaultSeverity, Visibility visibility) {
        return new IncidentTypeView(new IncidentTypeId(UUID.randomUUID()), name, description, defaultSeverity, visibility, true);
    }
}
