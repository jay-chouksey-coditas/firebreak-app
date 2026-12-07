package com.firebreak.catalog.internal.graph;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.catalog.api.Direction;
import com.firebreak.catalog.api.Relation;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-GRAPH-001..003/005/007/008/040..042/044/048/049 (traversal level), DEP-007, LIFE-004/043. */
class GraphTraversalTest {

    /** Builds snapshots from "x>y" edge strings meaning "x depends on y". */
    private static final class G {
        final Map<String, ServiceId> ids = new LinkedHashMap<>();
        final List<GraphSnapshot.Edge> edges = new ArrayList<>();
        final TeamId team = new TeamId(UUID.randomUUID());

        ServiceId id(String k) {
            return ids.computeIfAbsent(k, x -> new ServiceId(UUID.randomUUID()));
        }

        G edge(String from, String to) {
            edges.add(new GraphSnapshot.Edge(id(from), id(to)));
            return this;
        }

        GraphSnapshot snapshot(String... archived) {
            Set<String> gone = Set.of(archived);
            List<GraphSnapshot.Node> nodes = ids.entrySet().stream().filter(e -> !gone.contains(e.getKey()))
                    .map(e -> new GraphSnapshot.Node(e.getValue(), e.getKey(), e.getKey(), null, team, null)).toList();
            return new GraphSnapshot(nodes, edges);
        }
    }

    private static Map<String, Integer> distances(G g, GraphTraversal.Walk w) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (GraphTraversal.Visit v : w.nodes()) {
            g.ids.forEach((k, id) -> {
                if (id.equals(v.id())) {
                    out.put(k, v.distance());
                }
            });
        }
        return out;
    }

    private static G sample() {
        return new G().edge("A", "B").edge("A", "C").edge("B", "D").edge("E", "A");
    }

    @Test
    void upstreamDepthOneIsDirectDependencies() {
        G g = sample();
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A")), Direction.UPSTREAM, 1);
        assertThat(distances(g, w)).containsOnlyKeys("A", "B", "C").containsEntry("A", 0).containsEntry("B", 1);
        assertThat(w.edges()).hasSize(2);
        assertThat(w.truncated()).isTrue();
    }

    @Test
    void downstreamDepthOneIsDependents() {
        G g = sample();
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A")), Direction.DOWNSTREAM, 1);
        assertThat(distances(g, w)).containsOnlyKeys("A", "E");
        assertThat(w.nodes()).filteredOn(v -> v.relation() == Relation.DOWNSTREAM).hasSize(1);
        assertThat(w.truncated()).isFalse();
    }

    @Test
    void bothIsTheUnionWithRelationsPerSide() {
        G g = sample();
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A")), Direction.BOTH, 1);
        assertThat(distances(g, w)).containsOnlyKeys("A", "B", "C", "E");
        Map<ServiceId, Relation> rel = new LinkedHashMap<>();
        w.nodes().forEach(v -> rel.put(v.id(), v.relation()));
        assertThat(rel.get(g.id("A"))).isEqualTo(Relation.AFFECTED);
        assertThat(rel.get(g.id("B"))).isEqualTo(Relation.UPSTREAM);
        assertThat(rel.get(g.id("E"))).isEqualTo(Relation.DOWNSTREAM);
    }

    @Test
    void twoNodeCycleTerminatesWithEachNodeAndEdgeOnce() {
        G g = new G().edge("A", "B").edge("B", "A");
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A")), Direction.BOTH, 5);
        assertThat(w.nodes()).hasSize(2);
        assertThat(w.edges()).hasSize(2);
        assertThat(w.truncated()).isFalse();
    }

    @Test
    void threeCycleGivesIncreasingDistances() {
        G g = new G().edge("A", "B").edge("B", "C").edge("C", "A");
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A")), Direction.UPSTREAM, 5);
        assertThat(distances(g, w)).containsEntry("A", 0).containsEntry("B", 1).containsEntry("C", 2);
    }

    @Test
    void diamondNodeAppearsOnceWithAllFourEdges() {
        G g = new G().edge("A", "B").edge("A", "C").edge("B", "D").edge("C", "D");
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A")), Direction.UPSTREAM, 3);
        assertThat(w.nodes()).hasSize(4);
        assertThat(distances(g, w)).containsEntry("D", 2);
        assertThat(w.edges()).hasSize(4);
    }

    @Test
    void archivedNodesAreNeverEnteredOrTraversedThrough() {
        G g = new G().edge("A", "B").edge("B", "C");
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot("B"), Set.of(g.id("A")), Direction.UPSTREAM, 5);
        assertThat(distances(g, w)).containsOnlyKeys("A");
        assertThat(w.edges()).isEmpty();
    }

    @Test
    void isolatedAndEmptyAndMultiFocus() {
        G g = new G().edge("A", "B");
        g.id("Z");
        GraphTraversal.Walk isolated = GraphTraversal.walk(g.snapshot(), Set.of(g.id("Z")), Direction.BOTH, 3);
        assertThat(isolated.nodes()).hasSize(1);
        assertThat(isolated.truncated()).isFalse();
        assertThat(GraphTraversal.walk(g.snapshot(), Set.of(), Direction.BOTH, 3).nodes()).isEmpty();
        GraphTraversal.Walk both = GraphTraversal.walk(g.snapshot(), Set.of(g.id("A"), g.id("B")), Direction.BOTH, 1);
        assertThat(both.nodes()).allMatch(v -> v.distance() == 0 && v.relation() == Relation.AFFECTED);
    }

    @Test
    void depthLimitsAndTruncation() {
        G g = new G();
        for (int i = 1; i < 10; i++) {
            g.edge("g" + i, "g" + (i + 1));
        }
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("g1")), Direction.UPSTREAM, 3);
        assertThat(distances(g, w)).containsOnlyKeys("g1", "g2", "g3", "g4");
        assertThat(w.truncated()).isTrue();
        GraphTraversal.Walk all = GraphTraversal.walk(g.snapshot(), Set.of(g.id("g1")), Direction.UPSTREAM, 9);
        assertThat(all.nodes()).hasSize(10);
        assertThat(all.truncated()).isFalse();
    }

    @Test
    void denseGraphTerminates() {
        G g = new G();
        for (int i = 0; i < 200; i++) {
            for (int j = 1; j <= 20; j++) {
                g.edge("n" + i, "n" + ((i + j * 7) % 200));
            }
        }
        GraphTraversal.Walk w = GraphTraversal.walk(g.snapshot(), Set.of(g.id("n0")), Direction.BOTH, 5);
        assertThat(w.nodes().size()).isLessThanOrEqualTo(200);
        assertThat(w.nodes().stream().map(GraphTraversal.Visit::id).distinct().count()).isEqualTo(w.nodes().size());
    }
}
