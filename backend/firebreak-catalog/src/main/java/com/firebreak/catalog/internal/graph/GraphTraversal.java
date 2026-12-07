package com.firebreak.catalog.internal.graph;

import com.firebreak.catalog.api.Direction;
import com.firebreak.catalog.api.Relation;
import com.firebreak.common.ServiceId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Breadth-first walk over a {@link GraphSnapshot} with a visited map and a depth limit, so cycles (allowed, I5) end.
 * {@code BOTH} is the union of an UPSTREAM and a DOWNSTREAM walk; a node reached by both keeps the smaller distance
 * (UPSTREAM on a tie). Nodes outside the snapshot (archived, unknown) are never entered.
 */
public final class GraphTraversal {

    /** A node reached by the walk. {@code relation} is AFFECTED for focus nodes. */
    public record Visit(ServiceId id, int distance, Relation relation) {
    }

    /** The result: nodes by distance, then key; edges only between returned nodes; {@code truncated} if more lies beyond. */
    public record Walk(List<Visit> nodes, List<GraphSnapshot.Edge> edges, boolean truncated) {
    }

    private GraphTraversal() {}

    public static Walk walk(GraphSnapshot g, Set<ServiceId> focus, Direction direction, int depth) {
        Map<ServiceId, Visit> result = new LinkedHashMap<>();
        for (ServiceId f : focus) {
            if (g.contains(f)) {
                result.put(f, new Visit(f, 0, Relation.AFFECTED));
            }
        }
        boolean truncated = false;
        if (direction == Direction.UPSTREAM || direction == Direction.BOTH) {
            truncated |= expand(g, result, focus, true, depth);
        }
        if (direction == Direction.DOWNSTREAM || direction == Direction.BOTH) {
            truncated |= expand(g, result, focus, false, depth);
        }
        List<Visit> nodes = new ArrayList<>(result.values());
        nodes.sort(Comparator.comparingInt(Visit::distance).thenComparing(v -> g.node(v.id()).key()));
        List<GraphSnapshot.Edge> edges = new ArrayList<>();
        Set<ServiceId> in = result.keySet();
        for (Visit v : nodes) {
            for (ServiceId to : g.upstreamOf(v.id())) {
                if (in.contains(to)) {
                    edges.add(new GraphSnapshot.Edge(v.id(), to));
                }
            }
        }
        edges.sort(Comparator.comparing((GraphSnapshot.Edge e) -> g.node(e.from()).key())
                .thenComparing(e -> g.node(e.to()).key()));
        return new Walk(nodes, edges, truncated);
    }

    /** One directional BFS merged into {@code result}; returns true if nodes exist beyond the depth limit. */
    private static boolean expand(GraphSnapshot g, Map<ServiceId, Visit> result, Set<ServiceId> focus, boolean up, int depth) {
        Map<ServiceId, Integer> dist = new LinkedHashMap<>();
        ArrayDeque<ServiceId> queue = new ArrayDeque<>();
        for (ServiceId f : focus) {
            if (g.contains(f)) {
                dist.put(f, 0);
                queue.add(f);
            }
        }
        boolean truncated = false;
        Relation relation = up ? Relation.UPSTREAM : Relation.DOWNSTREAM;
        while (!queue.isEmpty()) {
            ServiceId cur = queue.poll();
            int d = dist.get(cur);
            Set<ServiceId> next = up ? g.upstreamOf(cur) : g.downstreamOf(cur);
            if (d >= depth) {
                for (ServiceId n : new LinkedHashSet<>(next)) {
                    if (!dist.containsKey(n)) {
                        truncated = true;
                    }
                }
                continue;
            }
            for (ServiceId n : next) {
                if (!dist.containsKey(n)) {
                    dist.put(n, d + 1);
                    queue.add(n);
                    Visit existing = result.get(n);
                    if (existing == null) {
                        result.put(n, new Visit(n, d + 1, relation));
                    } else if (existing.relation() != Relation.AFFECTED && d + 1 < existing.distance()) {
                        result.put(n, new Visit(n, d + 1, relation));
                    }
                }
            }
        }
        return truncated;
    }
}
