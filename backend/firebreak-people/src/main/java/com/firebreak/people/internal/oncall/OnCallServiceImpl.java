package com.firebreak.people.internal.oncall;

import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.people.api.OnCallAnswer;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallService;
import com.firebreak.people.api.OnCallSource;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.OnCallWarning;
import com.firebreak.people.api.spi.OnCallProvider;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.api.spi.OnCallReferenceNotFoundException;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.SpiTimeouts;
import com.firebreak.people.internal.port.CatalogPort;
import com.firebreak.people.internal.port.DirectoryPort;
import com.firebreak.people.internal.port.IncidentPort;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Who is on call (FR-PPL-03, FR-PPL-05, decisions D1, D2, D3). The tool answers when it is connected and reachable within the
 * 3 s SPI timeout; a broken reference, a missing tool or an outage never surfaces as an error: the answer comes from the cache
 * (stale) or the owning team. "Nobody on call" is reported as an empty list, never hidden by a fallback.
 */
@Service
public class OnCallServiceImpl implements OnCallService {

    private static final Logger LOG = LoggerFactory.getLogger(OnCallServiceImpl.class);

    private final CatalogPort catalog;
    private final DirectoryPort directory;
    private final IncidentPort incidents;
    private final ObjectProvider<OnCallProvider> providers;
    private final OnCallCache cache;
    private final SpiTimeouts timeouts;
    private final Caller caller;
    private final Clock clock;

    public OnCallServiceImpl(CatalogPort catalog, DirectoryPort directory, IncidentPort incidents, ObjectProvider<OnCallProvider> providers,
            OnCallCache cache, SpiTimeouts timeouts, Caller caller, Clock clock) {
        this.catalog = catalog;
        this.directory = directory;
        this.incidents = incidents;
        this.providers = providers;
        this.cache = cache;
        this.timeouts = timeouts;
        this.caller = caller;
        this.clock = clock;
    }

    public static String serviceRef(ServiceId id) {
        return "service:" + id.value();
    }

    public static String teamRef(TeamId id) {
        return "team:" + id.value();
    }

    @Override
    public OnCallAnswer forService(ServiceId service) {
        return forService(caller.org(), service);
    }

    @Override
    public OnCallAnswer forTeam(TeamId team) {
        return forTeam(caller.org(), team);
    }

    @Override
    public List<OnCallAnswer> forIncident(IncidentId incident) {
        OrgId org = caller.org();
        IncidentPort.IncidentInfo info = incidents.incident(incident).orElseThrow(() -> new NotFoundException("Incident not found"));
        Set<ServiceId> ids = new LinkedHashSet<>(info.services().stream().sorted(java.util.Comparator.comparing(s -> s.value().toString())).toList());
        Set<ServiceId> related = new LinkedHashSet<>();
        for (ServiceId s : ids) {
            related.addAll(catalog.relatedServices(org, s));
        }
        related.removeAll(ids);
        List<OnCallAnswer> answers = new ArrayList<>();
        for (ServiceId s : ids) {
            answers.add(forService(org, s));
        }
        for (ServiceId s : related) {
            answers.add(forService(org, s));
        }
        return answers;
    }

    /** The on-call answer of a service, for the explicit organisation (paging runs outside a request). */
    public OnCallAnswer forService(OrgId org, ServiceId service) {
        CatalogPort.ServiceRef ref = catalog.service(org, service).orElseThrow(() -> new NotFoundException("Service not found"));
        return lookup(org, serviceRef(service), ref.onCall(), ref.owningTeam());
    }

    public OnCallAnswer forTeam(OrgId org, TeamId team) {
        if (!directory.teamExists(org, team)) {
            throw new NotFoundException("Team not found");
        }
        return lookup(org, teamRef(team), directory.teamOnCallRef(org, team).orElse(null), team);
    }

    /** The last answer the tool gave for the target within 24 h, for the NFR-02 fallback. */
    public Optional<OnCallAnswer> lastKnown(OrgId org, String targetRef) {
        return cache.lastKnown(org, targetRef);
    }

    /** The people to reach when no tool covers the target: escalation contacts, else leads, else members (decision D1). */
    public List<OnCallResponder> owningTeamResponders(OrgId org, TeamId team) {
        if (team == null) {
            return List.of();
        }
        return directory.escalationContacts(org, team).stream().map(u -> new OnCallResponder(u.id(), u.name(), u.email(), 1, null)).toList();
    }

    private OnCallAnswer lookup(OrgId org, String target, OnCallRef ref, TeamId owningTeam) {
        if (ref == null) {
            return teamAnswer(org, target, owningTeam, OnCallWarning.TOOL_NOT_CONNECTED);
        }
        OnCallProvider provider = providers.orderedStream().filter(p -> p.tool() == ref.tool()).findFirst().orElse(null);
        if (provider == null || !connected(provider, org)) {
            return teamAnswer(org, target, owningTeam, OnCallWarning.TOOL_NOT_CONNECTED);
        }
        Optional<OnCallAnswer> fresh = cache.fresh(org, target);
        if (fresh.isPresent()) {
            return fresh.get();
        }
        try {
            List<OnCallResponder> responders = timeouts.call(() -> provider.currentOnCall(org, ref)).stream().map(r -> map(org, r)).toList();
            OnCallAnswer answer = new OnCallAnswer(target, source(provider.tool()), responders, clock.instant(), false, null);
            cache.put(org, target, answer);
            return answer;
        } catch (OnCallReferenceNotFoundException e) {
            return teamAnswer(org, target, owningTeam, OnCallWarning.REFERENCE_NOT_FOUND);
        } catch (RuntimeException e) {
            // timeout or outage of the tool (NFR-02): the last known answer, marked stale, else the owning team
            LOG.warn("On-call lookup via {} failed for {}: {}", ref.tool(), target, e.getClass().getSimpleName());
            Optional<OnCallAnswer> last = cache.lastKnown(org, target);
            if (last.isPresent()) {
                OnCallAnswer a = last.get();
                return new OnCallAnswer(target, a.source(), a.responders(), a.fetchedAt(), true, null);
            }
            return teamAnswer(org, target, owningTeam, null);
        }
    }

    private boolean connected(OnCallProvider provider, OrgId org) {
        try {
            return timeouts.call(() -> provider.isConnected(org));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private OnCallAnswer teamAnswer(OrgId org, String target, TeamId team, OnCallWarning warning) {
        return new OnCallAnswer(target, OnCallSource.OWNING_TEAM_FALLBACK, owningTeamResponders(org, team), clock.instant(), false, warning);
    }

    /** A responder named by the tool, matched to a Firebreak user by email (case-insensitive). No account is created here. */
    private OnCallResponder map(OrgId org, OnCallResponder r) {
        if (r.userId() != null || r.email() == null || r.email().isBlank()) {
            return r;
        }
        return directory.userByEmail(org, r.email()).map(u -> new OnCallResponder(u.id(), r.name() == null ? u.name() : r.name(), r.email(),
                r.level(), r.until())).orElse(r);
    }

    private static OnCallSource source(OnCallTool tool) {
        return OnCallSource.valueOf(tool.name());
    }
}
