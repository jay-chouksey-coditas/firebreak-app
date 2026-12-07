package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.AlertQueryService;
import com.firebreak.incident.api.AlertView;
import com.firebreak.incident.api.IncidentFilter;
import com.firebreak.incident.api.IncidentQueryService;
import com.firebreak.incident.api.IncidentSummary;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.internal.persistence.AlertRepository;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Reads of incidents and their alerts. Visibility is applied in the query itself, so lists, totals and by-number lookups
 * never reveal a restricted incident to a non-member (NFR-08).
 */
@Service
public class IncidentQueryServiceImpl implements IncidentQueryService, AlertQueryService {

    private final IncidentRepository incidents;
    private final AlertRepository alerts;
    private final IncidentGate gate;
    private final IncidentAccessImpl access;
    private final IncidentViews views;
    private final AccessPolicy policy;
    private final Caller caller;

    public IncidentQueryServiceImpl(IncidentRepository incidents, AlertRepository alerts, IncidentGate gate, IncidentAccessImpl access,
            IncidentViews views, AccessPolicy policy, Caller caller) {
        this.incidents = incidents;
        this.alerts = alerts;
        this.gate = gate;
        this.access = access;
        this.views = views;
        this.policy = policy;
        this.caller = caller;
    }

    @Override
    public IncidentView get(IncidentId id) {
        return views.of(gate.viewable(id));
    }

    @Override
    public Optional<IncidentView> findByNumber(long number) {
        OrgId org = caller.org();
        return incidents.findByNumber(org, number)
                .filter(i -> access.canView(org, caller.actor(), i.id(), i.visibility()))
                .map(views::of);
    }

    @Override
    public Page<IncidentSummary> list(IncidentFilter filter, PageRequest page) {
        OrgId org = caller.org();
        policy.require(org, caller.actor(), Capability.VIEW_INCIDENTS);
        IncidentFilter f = filter == null ? IncidentFilter.none() : filter;
        var rows = incidents.list(org, caller.user().orElse(null), f, page.page(), page.size());
        return new Page<>(rows.items(), page.page(), page.size(), rows.total());
    }

    @Override
    public List<AlertView> alertsFor(IncidentId incident) {
        gate.viewable(incident);
        return alerts.byIncident(incident);
    }
}
