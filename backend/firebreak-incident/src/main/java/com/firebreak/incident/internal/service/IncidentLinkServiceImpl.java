package com.firebreak.incident.internal.service;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.incident.api.IncidentLink;
import com.firebreak.incident.api.IncidentLinkService;
import com.firebreak.incident.api.LinkKind;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * The channel and video bridge links of an incident (FR-DEC-04). integrations and system callers need no incident access;
 * a user must be able to edit. Links never change the incident version and publish no push event.
 */
@Service
public class IncidentLinkServiceImpl implements IncidentLinkService {

    private final IncidentRepository incidents;
    private final IncidentGate gate;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;

    public IncidentLinkServiceImpl(IncidentRepository incidents, IncidentGate gate, Caller caller, UnitOfWork uow, AuditRecorder audit) {
        this.incidents = incidents;
        this.gate = gate;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
    }

    private Incident load(IncidentId id) {
        return caller.present() && caller.actor() instanceof Actor.UserActor ? gate.editable(id) : gate.system(id);
    }

    private Actor actor() {
        return caller.present() ? caller.actor() : new Actor.SystemActor("integrations");
    }

    @Override
    public void setLink(IncidentId id, LinkKind kind, URI url, String label) {
        if (kind == null || url == null || url.getScheme() == null || url.getHost() == null
                || !(url.getScheme().toLowerCase(Locale.ROOT).equals("http") || url.getScheme().toLowerCase(Locale.ROOT).equals("https"))) {
            throw Check.invalid("url: must be an http or https address");
        }
        String text = Check.optional("label", label, 200);
        uow.run(out -> {
            Incident i = load(id);
            Map<String, Object> before = linksJson(incidents.links(id));
            incidents.setLink(i.orgId(), id, new IncidentLink(kind, url, text));
            audit.record(out, i.orgId(), actor(), AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, before,
                    linksJson(incidents.links(id)));
            return null;
        });
    }

    @Override
    public void removeLink(IncidentId id, LinkKind kind) {
        uow.run(out -> {
            Incident i = load(id);
            List<IncidentLink> before = incidents.links(id);
            if (before.stream().noneMatch(l -> l.kind() == kind)) {
                return null;
            }
            incidents.removeLink(id, kind);
            audit.record(out, i.orgId(), actor(), AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, linksJson(before),
                    linksJson(incidents.links(id)));
            return null;
        });
    }

    private static Map<String, Object> linksJson(List<IncidentLink> links) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (IncidentLink l : links) {
            m.put(l.kind().name(), l.url().toString());
        }
        return m;
    }
}
