package com.firebreak.catalog.api;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.util.List;
import java.util.Set;

/**
 * Writes to the service catalog. There is deliberately no delete: services are archived (NFR-11). Every method checks
 * the rights of the actor and the expected version where one is given, and publishes its events and an audit event.
 */
public interface CatalogAdmin {

    ServiceView create(OrgId org, Actor actor, ServiceDraft draft);

    /** Creates with initial dependencies and runbook links (used by REST). */
    ServiceView create(OrgId org, Actor actor, ServiceDraft draft, Set<ServiceId> dependsOn, List<RunbookLinkDraft> runbooks);

    ServiceView update(OrgId org, Actor actor, ServiceId id, ServiceDraft draft, long expectedVersion);

    void archive(OrgId org, Actor actor, ServiceId id);

    void restore(OrgId org, Actor actor, ServiceId id);

    void setDependencies(OrgId org, Actor actor, ServiceId id, Set<ServiceId> dependsOn, long expectedVersion);

    void setRunbooks(OrgId org, Actor actor, ServiceId id, List<RunbookLinkDraft> links, long expectedVersion);
}
