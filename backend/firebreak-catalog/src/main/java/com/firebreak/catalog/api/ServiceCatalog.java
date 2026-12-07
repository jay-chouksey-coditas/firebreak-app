package com.firebreak.catalog.api;

import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Read access to the service catalog. Every method is scoped to the given organisation. */
public interface ServiceCatalog {

    Optional<ServiceView> find(OrgId org, ServiceId id);

    Optional<ServiceView> findByKey(OrgId org, String key);

    /** Batch lookup; keeps archived services and silently drops unknown or other-organisation ids. */
    List<ServiceView> findAll(OrgId org, Collection<ServiceId> ids);

    /** @throws com.firebreak.common.ValidationException for a bad page or size */
    ServicePage search(OrgId org, ServiceQuery q);

    List<ServiceSummary> findByOwningTeam(OrgId org, TeamId team);

    /** Runbook links in display order (FR-ACT-07). Empty for an unknown service. */
    List<RunbookLink> runbooks(OrgId org, ServiceId id);

    boolean isActive(OrgId org, ServiceId id);

    /** Rules of all ACTIVE services, for alert matching in {@code integrations} (decision D4). */
    List<ServiceAlertMatchRules> alertMatchRules(OrgId org);
}
