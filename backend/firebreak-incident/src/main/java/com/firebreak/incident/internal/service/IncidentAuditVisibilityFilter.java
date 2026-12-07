package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.spi.AuditEntryRef;
import com.firebreak.admin.api.spi.AuditVisibilityFilter;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.MemberRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Hides audit entries about restricted incidents from admins who are not members (NFR-08, specs 4 SPIs implemented).
 * Entries about anything else (configuration, other modules) are visible. An entry whose incident cannot be told, or that
 * belongs to another organisation, is hidden. Once an incident is made standard its earlier entries become visible.
 */
@Component
public class IncidentAuditVisibilityFilter implements AuditVisibilityFilter {

    private final IncidentRepository incidents;
    private final MemberRepository members;

    public IncidentAuditVisibilityFilter(IncidentRepository incidents, MemberRepository members) {
        this.incidents = incidents;
        this.members = members;
    }

    @Override
    public boolean visible(OrgId org, UserId viewer, AuditEntryRef entry) {
        Optional<IncidentId> incident = incidentOf(entry);
        if (incident.isEmpty()) {
            return !AuditRecorder.INCIDENT.equals(entry.entityType());
        }
        return incidents.header(incident.get()).map(h -> {
            if (!h.orgId().equals(org)) {
                return false;
            }
            return h.visibility() == Visibility.STANDARD || (viewer != null && members.find(incident.get(), viewer).isPresent());
        }).orElse(true);
    }

    private static Optional<IncidentId> incidentOf(AuditEntryRef entry) {
        if (entry.incidentId() != null) {
            return Optional.of(entry.incidentId());
        }
        if (!AuditRecorder.INCIDENT.equals(entry.entityType())) {
            return Optional.empty();
        }
        try {
            return Optional.of(new IncidentId(UUID.fromString(entry.entityId())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
