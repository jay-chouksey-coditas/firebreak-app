package com.firebreak.catalog.internal.graph;

import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The ACTIVE services of one organisation and the edges between them, loaded once and walked in memory. "A depends on
 * B" is the edge {@code A -> B}; B is upstream of A.
 */
public final class GraphSnapshot {

    /** A service in the snapshot. */
    public record Node(ServiceId id, String key, String name, Tier tier, TeamId owningTeamId, OnCallReference onCallRef) {
    }

    /** One edge: {@code from} depends on {@code to}. */
    public record Edge(ServiceId from, ServiceId to) {
    }

    private final Map<ServiceId, Node> nodes = new HashMap<>();
    private final Map<ServiceId, Set<ServiceId>> upstream = new HashMap<>();
    private final Map<ServiceId, Set<ServiceId>> downstream = new HashMap<>();

    public GraphSnapshot(List<Node> nodeList, List<Edge> edges) {
        nodeList.forEach(n -> nodes.put(n.id(), n));
        for (Edge e : edges) {
            if (nodes.containsKey(e.from()) && nodes.containsKey(e.to())) {
                upstream.computeIfAbsent(e.from(), k -> new HashSet<>()).add(e.to());
                downstream.computeIfAbsent(e.to(), k -> new HashSet<>()).add(e.from());
            }
        }
    }

    public Node node(ServiceId id) {
        return nodes.get(id);
    }

    public boolean contains(ServiceId id) {
        return nodes.containsKey(id);
    }

    /** What the service depends on. */
    public Set<ServiceId> upstreamOf(ServiceId id) {
        return upstream.getOrDefault(id, Set.of());
    }

    /** What depends on the service. */
    public Set<ServiceId> downstreamOf(ServiceId id) {
        return downstream.getOrDefault(id, Set.of());
    }
}
