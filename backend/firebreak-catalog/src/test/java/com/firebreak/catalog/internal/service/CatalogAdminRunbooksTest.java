package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.RunbookLinksChanged;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TC-CAT-RUN-001..005/024/028/044/045, AUTH-003, AUD-005, EVT-007. */
class CatalogAdminRunbooksTest {

    private final CatalogFixture f = new CatalogFixture();

    private static RunbookLinkDraft link(String title, String url) {
        return new RunbookLinkDraft(null, title, url, List.of());
    }

    private long version(ServiceView v) {
        return f.reload(v).version();
    }

    @Test
    void linksGetIdsAndPositionsFromOrder() {
        ServiceView a = f.create("a");
        f.events.clear();
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(link("A", "https://wiki/a"), link("B", "http://wiki/b")), version(a));
        List<RunbookLink> links = f.catalog.runbooks(f.orgA, a.id());
        assertThat(links).extracting(RunbookLink::title).containsExactly("A", "B");
        assertThat(links).extracting(RunbookLink::position).containsExactly(0, 1);
        assertThat(links).allSatisfy(l -> assertThat(l.id()).isNotNull());
        RunbookLinksChanged e = f.events.of(RunbookLinksChanged.class).get(0);
        assertThat(e.links()).isEqualTo(links);
        AuditEvent audit = f.events.of(AuditEvent.class).get(0);
        assertThat(audit.before()).contains("\"runbooks\":[]");
        assertThat(audit.after()).contains("https://wiki/a");
    }

    @Test
    void reorderingKeepsIdsWhenResentAndEmptyClears() {
        ServiceView a = f.create("a");
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(link("A", "https://wiki/a"), link("B", "https://wiki/b")), version(a));
        List<RunbookLink> before = f.catalog.runbooks(f.orgA, a.id());
        List<RunbookLinkDraft> reversed = List.of(
                new RunbookLinkDraft(before.get(1).id(), "B", "https://wiki/b", List.of()),
                new RunbookLinkDraft(before.get(0).id(), "A", "https://wiki/a", List.of()));
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), reversed, version(a));
        List<RunbookLink> after = f.catalog.runbooks(f.orgA, a.id());
        assertThat(after).extracting(RunbookLink::title).containsExactly("B", "A");
        assertThat(after.get(0).id()).isEqualTo(before.get(1).id());
        assertThat(after.get(1).id()).isEqualTo(before.get(0).id());

        f.events.clear();
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(), version(a));
        assertThat(f.events.of(RunbookLinksChanged.class).get(0).links()).isEmpty();
        assertThat(f.catalog.runbooks(f.orgA, a.id())).isEmpty();
    }

    @Test
    void unchangedListIsANoOp() {
        ServiceView a = f.create("a");
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(link("A", "https://wiki/a")), version(a));
        long v = version(a);
        f.events.clear();
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(link("A", "https://wiki/a")), v);
        assertThat(f.events.all()).isEmpty();
        assertThat(version(a)).isEqualTo(v);
    }

    @Test
    void twentyAreFineTwentyOneRejectedAndExistingLinksKept() {
        ServiceView a = f.create("a");
        List<RunbookLinkDraft> links = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            links.add(link("t" + i, "https://wiki/" + i));
        }
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), links, version(a));
        links.add(link("t20", "https://wiki/20"));
        assertThatThrownBy(() -> f.admins.setRunbooks(f.orgA, f.admin, a.id(), links, version(a)))
                .isInstanceOf(ValidationException.class);
        assertThat(f.catalog.runbooks(f.orgA, a.id())).hasSize(20);
    }

    @Test
    void badUrlAndStepsAreRejected() {
        ServiceView a = f.create("a");
        assertThatThrownBy(() -> f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(link("x", "javascript:alert(1)")), 0))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.admins.setRunbooks(f.orgA, f.admin, a.id(),
                List.of(new RunbookLinkDraft(null, "x", "https://wiki/x", List.of("s"))), 0)).isInstanceOf(ValidationException.class);
        assertThat(f.events.all().stream().filter(e -> e instanceof RunbookLinksChanged)).isEmpty();
    }

    @Test
    void staleVersionConflicts() {
        ServiceView a = f.create("a");
        f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(link("A", "https://wiki/a")), version(a));
        assertThatThrownBy(() -> f.admins.setRunbooks(f.orgA, f.admin, a.id(), List.of(), 0)).isInstanceOf(ConflictException.class);
    }

    @Test
    void owningTeamResponderMayEditOthersMayNot() {
        ServiceView a = f.create("a");
        assertThatThrownBy(() -> f.admins.setRunbooks(f.orgA, f.responder, a.id(), List.of(link("A", "https://wiki/a")), 0))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> f.admins.setRunbooks(f.orgA, f.viewer, a.id(), List.of(link("A", "https://wiki/a")), 0))
                .isInstanceOf(ForbiddenException.class);
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        f.events.clear();
        f.admins.setRunbooks(f.orgA, f.responder, a.id(), List.of(link("A", "https://wiki/a")), 0);
        assertThat(f.events.of(RunbookLinksChanged.class).get(0).actor()).isEqualTo(f.responder);
        assertThat(f.events.of(AuditEvent.class).get(0).actor()).isEqualTo(f.responder);
    }

    @Test
    void createWithRunbooks() {
        ServiceView a = f.admins.create(f.orgA, f.admin, f.draft("a"), java.util.Set.of(), List.of(link("A", "https://wiki/a")));
        assertThat(f.catalog.runbooks(f.orgA, a.id())).hasSize(1);
    }
}
