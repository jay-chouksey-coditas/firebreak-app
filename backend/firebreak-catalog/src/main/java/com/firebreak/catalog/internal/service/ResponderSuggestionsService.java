package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.Direction;
import com.firebreak.catalog.api.Relation;
import com.firebreak.catalog.api.ResponderSuggestions;
import com.firebreak.catalog.api.ServiceContact;
import com.firebreak.catalog.internal.graph.GraphSnapshot;
import com.firebreak.catalog.internal.graph.GraphTraversal;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Implements {@link ResponderSuggestions}: database reads only, no external calls (NFR-04). */
@Service
public class ResponderSuggestionsService implements ResponderSuggestions {

    private final ServiceRepository repo;

    public ResponderSuggestionsService(ServiceRepository repo) {
        this.repo = repo;
    }

    /** Loads the organisation's ACTIVE services and edges for one walk. */
    public GraphSnapshot snapshot(OrgId org) {
        List<GraphSnapshot.Node> nodes = repo.findActive(org).stream()
                .map(r -> new GraphSnapshot.Node(r.id(), r.key(), r.name(), r.tier(), r.owningTeamId(), r.onCallRef())).toList();
        List<GraphSnapshot.Edge> edges = repo.activeEdges(org).stream()
                .map(e -> new GraphSnapshot.Edge(e.from(), e.to())).toList();
        return new GraphSnapshot(nodes, edges);
    }

    @Override
    public List<ServiceContact> contactsFor(OrgId org, Set<ServiceId> affected, int dependencyDepth) {
        if (dependencyDepth < 0 || dependencyDepth > MAX_DEPTH) {
            throw new ValidationException("Invalid request", List.of("dependencyDepth: must be between 0 and " + MAX_DEPTH));
        }
        if (affected == null || affected.isEmpty()) {
            return List.of();
        }
        List<ServiceRow> focusRows = repo.findAll(org, affected);
        List<ServiceContact> out = new ArrayList<>();
        Set<ServiceId> focusIds = new HashSet<>();
        for (ServiceRow r : focusRows) {
            focusIds.add(r.id());
            out.add(contact(r.id(), r.name(), r.tier(), Relation.AFFECTED, 0, r.owningTeamId(),
                    Optional.ofNullable(r.onCallRef())));
        }
        boolean anyActive = focusRows.stream().anyMatch(ServiceRow::active);
        if (dependencyDepth > 0 && anyActive) {
            GraphSnapshot g = snapshot(org);
            GraphTraversal.Walk walk = GraphTraversal.walk(g, focusIds, Direction.BOTH, dependencyDepth);
            for (GraphTraversal.Visit v : walk.nodes()) {
                if (focusIds.contains(v.id())) {
                    continue;
                }
                GraphSnapshot.Node n = g.node(v.id());
                out.add(contact(n.id(), n.name(), n.tier(), v.relation(), v.distance(), n.owningTeamId(),
                        Optional.ofNullable(n.onCallRef())));
            }
        }
        out.sort(Comparator.comparingInt(ServiceContact::distance)
                .thenComparing(c -> c.name().toLowerCase(Locale.ROOT))
                .thenComparing(c -> c.serviceId().value()));
        return out;
    }

    private static ServiceContact contact(ServiceId id, String name, com.firebreak.catalog.api.Tier tier, Relation relation,
            int distance, com.firebreak.common.TeamId team, Optional<com.firebreak.catalog.api.OnCallReference> ref) {
        return new ServiceContact(id, name, tier, relation, distance, team, ref);
    }
}
