package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.ServiceAlertMatchRules;
import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.api.ServicePage;
import com.firebreak.catalog.api.ServiceQuery;
import com.firebreak.catalog.api.ServiceSummary;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Implements {@link ServiceCatalog}. Read-only, no request context (also called from async listeners), every query
 * filtered by organisation.
 */
@Service
public class ServiceCatalogService implements ServiceCatalog {

    private final ServiceRepository repo;
    private final ServiceViews views;

    public ServiceCatalogService(ServiceRepository repo, ServiceViews views) {
        this.repo = repo;
        this.views = views;
    }

    @Override
    public Optional<ServiceView> find(OrgId org, ServiceId id) {
        return repo.find(org, id).map(r -> views.view(org, r));
    }

    @Override
    public Optional<ServiceView> findByKey(OrgId org, String key) {
        return repo.findByKey(org, key).map(r -> views.view(org, r));
    }

    @Override
    public List<ServiceView> findAll(OrgId org, Collection<ServiceId> ids) {
        return views.views(org, repo.findAll(org, ids));
    }

    @Override
    public ServicePage search(OrgId org, ServiceQuery q) {
        if (q.page() < 0) {
            throw new ValidationException("Invalid query", List.of("page: must not be negative"));
        }
        if (q.size() < 1 || q.size() > ServiceQuery.MAX_SIZE) {
            throw new ValidationException("Invalid query", List.of("size: must be between 1 and " + ServiceQuery.MAX_SIZE));
        }
        ServiceRepository.Page page = repo.search(org, q);
        return new ServicePage(page.rows().stream().map(ServiceViews::summary).toList(), page.total(), q.page(), q.size());
    }

    @Override
    public List<ServiceSummary> findByOwningTeam(OrgId org, TeamId team) {
        return repo.findByOwningTeam(org, team).stream().map(ServiceViews::summary).toList();
    }

    @Override
    public List<RunbookLink> runbooks(OrgId org, ServiceId id) {
        return repo.find(org, id).map(r -> views.view(org, r).runbooks()).orElse(List.of());
    }

    @Override
    public boolean isActive(OrgId org, ServiceId id) {
        return repo.find(org, id).map(ServiceRow::active).orElse(false);
    }

    @Override
    public List<ServiceAlertMatchRules> alertMatchRules(OrgId org) {
        List<ServiceRow> active = repo.findActive(org);
        ServiceRepository.Children c = repo.children(org, active.stream().map(ServiceRow::id).toList());
        return active.stream().filter(r -> !c.rules().getOrDefault(r.id(), List.of()).isEmpty())
                .map(r -> new ServiceAlertMatchRules(r.id(), c.rules().get(r.id()))).toList();
    }
}
