package com.firebreak.incident.internal.service;

import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.ValidationException;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.internal.persistence.SeverityRepository;
import com.firebreak.incident.internal.persistence.TypeRepository;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Resolves and checks what an incident points at: severity, type and services of the caller organisation. */
@Component
public class References {

    private final SeverityRepository severities;
    private final TypeRepository types;
    private final ServiceCatalog catalog;

    public References(SeverityRepository severities, TypeRepository types, ServiceCatalog catalog) {
        this.severities = severities;
        this.types = types;
        this.catalog = catalog;
    }

    /** Invariant 2 of specs 3.1: the severity must be an active definition of the organisation. */
    public SeverityView activeSeverity(OrgId org, SeverityId id) {
        if (id == null) {
            throw Check.invalid("severityId: is required");
        }
        SeverityView s = severities.find(org, id).orElse(null);
        if (s == null || !s.active()) {
            throw Check.invalid("severityId: must be an active severity of this organisation");
        }
        return s;
    }

    /** @return the type, or null when {@code id} is null */
    public IncidentTypeView activeType(OrgId org, IncidentTypeId id) {
        if (id == null) {
            return null;
        }
        IncidentTypeView t = types.find(org, id).orElse(null);
        if (t == null || !t.active()) {
            throw Check.invalid("typeId: must be an active incident type of this organisation");
        }
        return t;
    }

    /** Services must exist in the catalog of the organisation (archived ones included, they may still be affected). */
    public Set<ServiceId> services(OrgId org, Set<ServiceId> ids) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        Set<ServiceId> found = catalog.findAll(org, ids).stream().map(ServiceView::id).collect(Collectors.toSet());
        List<String> missing = ids.stream().filter(i -> !found.contains(i)).map(i -> i.value().toString()).sorted().toList();
        if (!missing.isEmpty()) {
            throw new ValidationException("Invalid request", missing.stream().map(m -> "affectedServiceIds: unknown service " + m).toList());
        }
        return new LinkedHashSet<>(ids);
    }

    /** The explicit visibility, else the type default, else STANDARD. */
    public static Visibility visibility(Visibility explicit, IncidentTypeView type) {
        if (explicit != null) {
            return explicit;
        }
        return type != null && type.defaultVisibility() != null ? type.defaultVisibility() : Visibility.STANDARD;
    }
}
