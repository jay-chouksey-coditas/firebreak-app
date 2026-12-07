package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.ServiceSummary;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRepository.Children;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.common.OrgId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Assembles {@link ServiceView}s (core row plus children) in batches. */
@Component
public class ServiceViews {

    private final ServiceRepository repo;

    public ServiceViews(ServiceRepository repo) {
        this.repo = repo;
    }

    public List<ServiceView> views(OrgId org, List<ServiceRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Children c = repo.children(org, rows.stream().map(ServiceRow::id).toList());
        return rows.stream().map(r -> of(r, c)).toList();
    }

    public ServiceView view(OrgId org, ServiceRow row) {
        return views(org, List.of(row)).get(0);
    }

    public Optional<ServiceView> viewById(OrgId org, com.firebreak.common.ServiceId id) {
        return repo.find(org, id).map(r -> view(org, r));
    }

    static ServiceView of(ServiceRow r, Children c) {
        List<RunbookLink> runbooks = c.runbooks().getOrDefault(r.id(), List.of());
        return new ServiceView(r.id(), r.orgId(), r.key(), r.name(), r.owningTeamId(), r.tier(), r.onCallRef(), r.status(),
                r.ownerMissing(), r.version(), r.createdAt(), r.updatedAt(),
                new LinkedHashSet<>(c.dependencies().getOrDefault(r.id(), java.util.Set.of())), runbooks,
                c.rules().getOrDefault(r.id(), List.of()), List.of());
    }

    public static ServiceSummary summary(ServiceRow r) {
        return new ServiceSummary(r.id(), r.key(), r.name(), r.owningTeamId(), r.tier(), r.status(), r.ownerMissing());
    }
}
