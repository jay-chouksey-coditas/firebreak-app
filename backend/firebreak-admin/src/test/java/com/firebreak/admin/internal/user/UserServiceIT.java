package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.events.OrganisationCreated;
import com.firebreak.admin.api.events.OrgRoleChanged;
import com.firebreak.admin.api.events.UserCreated;
import com.firebreak.admin.api.events.UserDeactivated;
import com.firebreak.admin.api.events.UserReactivated;
import com.firebreak.admin.api.events.UserUpdated;
import com.firebreak.admin.internal.user.UserService.ProfileUpdate;
import com.firebreak.admin.support.FakeAuthEmailSender;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserServiceIT extends UserTestBase {

    private static String code(Throwable t) {
        return ((ConflictException) t).code();
    }

    // ---- sign-up (ORG-001/002/010/022)

    @Test
    void signUpCreatesAFreeOrgWithTheCreatorAsActiveAdminHoldingOneSeat() {
        UserRecord u = service.signUp("Acme", "Alice", "alice@acme.io");
        assertThat(u.role()).isEqualTo(OrgRole.ADMIN);
        assertThat(u.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(u.source()).isEqualTo(UserSource.MANUAL);
        var seats = service.seats(u.orgId());
        assertThat(seats.plan()).isEqualTo(Plan.FREE);
        assertThat(seats.used()).isEqualTo(1);
        assertThat(seats.purchased()).isNull();
        assertThat(service.seatHistory(u.id())).singleElement().satisfies(s -> {
            assertThat(s.type()).isEqualTo(OrgRole.ADMIN);
            assertThat(s.releasedAt()).isNull();
        });
    }

    @Test
    void signUpPublishesOrgAndUserEventsAndAudit() {
        UserRecord u = service.signUp("Acme", "Alice", "alice@acme.io");
        assertThat(events.of(OrganisationCreated.class)).hasSize(1);
        assertThat(events.of(UserCreated.class)).singleElement().satisfies(e -> {
            assertThat(e.orgRole()).isEqualTo(OrgRole.ADMIN);
            assertThat(e.source()).isEqualTo(UserSource.MANUAL);
            assertThat(e.userId()).isEqualTo(u.id());
        });
        assertThat(events.of(AuditEvent.class)).extracting(AuditEvent::entityType)
                .containsExactly("Organisation", "User");
    }

    @Test
    void signUpWithBlankOrgNameCreatesNothing() {
        assertThatThrownBy(() -> service.signUp("  ", "Alice", "alice@acme.io")).isInstanceOf(ValidationException.class);
        assertThat(jdbc.sql("select count(*) from app_user").query(Long.class).single()).isZero();
        assertThat(events.of(UserCreated.class)).isEmpty();
    }

    @Test
    void signUpWithAnEmailUsedElsewhereIsRefusedAndCreatesNoOrg() {
        OrgId other = free(1, 0, 0);
        UserRecord existing = raw(other, OrgRole.VIEWER, UserStatus.ACTIVE);
        long orgsBefore = jdbc.sql("select count(*) from organisation").query(Long.class).single();
        events.clear();
        assertThatThrownBy(() -> service.signUp("New Co", "Mallory", existing.email()))
                .isInstanceOf(ConflictException.class).satisfies(t -> assertThat(code(t)).isEqualTo("EMAIL_TAKEN"));
        assertThat(jdbc.sql("select count(*) from organisation").query(Long.class).single()).isEqualTo(orgsBefore);
        assertThat(events.all()).isEmpty();
    }

    // ---- invite (USR-001/002/003/018-022/036/049)

    @Test
    void inviteWithinTheFreeLimitCreatesAnInvitedUserWithSeatEventsAndEmail() {
        OrgId org = free(1, 2, 0);
        UserRecord u = service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.RESPONDER, false);
        assertThat(u.status()).isEqualTo(UserStatus.INVITED);
        assertThat(u.source()).isEqualTo(UserSource.MANUAL);
        assertThat(used(org)).isEqualTo(4);
        assertThat(events.of(UserCreated.class)).hasSize(1);
        assertThat(events.of(AuditEvent.class)).singleElement()
                .satisfies(a -> assertThat(a.action()).isEqualTo(AuditEvent.Action.CREATED));
        assertThat(emails.sent).singleElement().satisfies(s -> {
            assertThat(s.kind()).isEqualTo(FakeAuthEmailSender.Kind.INVITE);
            assertThat(s.email()).isEqualTo("bob@acme.io");
            assertThat(s.user()).isEqualTo(u.id());
        });
    }

    @Test
    void invitingAViewerNeverUsesASeat() {
        OrgId org = free(1, 4, 0);
        UserRecord v = service.invite(org, SYSTEM, "Vic", "vic@acme.io", OrgRole.VIEWER, false);
        assertThat(used(org)).isEqualTo(5);
        assertThat(service.seatHistory(v.id())).singleElement().satisfies(s -> assertThat(s.type()).isEqualTo(OrgRole.VIEWER));
    }

    @Test
    void acceptingAnInviteActivatesWithoutChangingTheSeatCount() {
        OrgId org = free(1, 0, 0);
        UserRecord u = service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.RESPONDER, false);
        int before = used(org);
        assertThat(service.acceptInvite(org, u.id()).status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(used(org)).isEqualTo(before);
        assertThatThrownBy(() -> service.acceptInvite(org, u.id())).isInstanceOf(ConflictException.class);
    }

    @Test
    void duplicateEmailIsRejectedCaseInsensitivelyAndAfterTrimming() {
        OrgId org = free(1, 0, 0);
        service.invite(org, SYSTEM, "Alice", "alice@acme.io", OrgRole.VIEWER, false);
        emails.reset();
        events.clear();
        for (String dup : new String[] {"alice@acme.io", "Alice@ACME.io", "  alice@acme.io "}) {
            assertThatThrownBy(() -> service.invite(org, SYSTEM, "X", dup, OrgRole.VIEWER, false))
                    .satisfies(t -> assertThat(code(t)).isEqualTo("EMAIL_TAKEN"));
        }
        assertThat(emails.sent).isEmpty();
        assertThat(events.all()).isEmpty();
    }

    @Test
    void emailBelongingToAnotherOrgIsRefusedWithTheSameAnswer() {
        OrgId a = free(1, 0, 0);
        OrgId b = free(1, 0, 0);
        UserRecord inB = raw(b, OrgRole.VIEWER, UserStatus.ACTIVE);
        assertThatThrownBy(() -> service.invite(a, SYSTEM, "X", inB.email(), OrgRole.VIEWER, false))
                .satisfies(t -> assertThat(code(t)).isEqualTo("EMAIL_TAKEN"));
    }

    @Test
    void surroundingWhitespaceIsTrimmedAndUnicodeNamesSurvive() {
        OrgId org = free(1, 0, 0);
        UserRecord u = service.invite(org, SYSTEM, "  Zoë Ñúñez 李雷 ", "  bob@acme.io ", OrgRole.VIEWER, false);
        assertThat(u.email()).isEqualTo("bob@acme.io");
        assertThat(reload(u).name()).isEqualTo("Zoë Ñúñez 李雷");
        assertThat(service.list(org, "Zoë", null, null, null, null).items()).hasSize(1);
    }

    @Test
    void invalidInviteInputIsRejectedWithNothingChanged() {
        OrgId org = free(1, 0, 0);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "A", "not-an-email", OrgRole.VIEWER, false))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "", "a@b.io", OrgRole.VIEWER, false)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "A", null, OrgRole.VIEWER, false)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "A", "a@b.io", null, false)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "x".repeat(101), "a@b.io", OrgRole.VIEWER, false))
                .isInstanceOf(ValidationException.class);
        assertThat(service.invite(org, SYSTEM, "x".repeat(100), "ok@b.io", OrgRole.VIEWER, false).name()).hasSize(100);
        assertThat(emails.sent).hasSize(1);
    }

    @Test
    void anEmailFailureDoesNotFailTheInvite() {
        OrgId org = free(1, 0, 0);
        emails.failWith(new RuntimeException("smtp down"));
        UserRecord u = service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.VIEWER, false);
        assertThat(reload(u).status()).isEqualTo(UserStatus.INVITED);
    }

    // ---- provisional users (USR-016/017)

    @Test
    void invitingAProvisionalUsersEmailReusesTheRecord() {
        OrgId org = free(1, 2, 0);
        UserRecord prov = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE, UserSource.PAGED_PROVISIONAL);
        events.clear();
        UserRecord u = service.invite(org, SYSTEM, "Paged Pat", prov.email(), OrgRole.RESPONDER, false);
        assertThat(u.id()).isEqualTo(prov.id());
        assertThat(u.role()).isEqualTo(OrgRole.RESPONDER);
        assertThat(used(org)).isEqualTo(4);
        assertThat(jdbc.sql("select count(*) from app_user where email_key = ?").params(prov.email()).query(Long.class).single()).isEqualTo(1);
        assertThat(events.of(OrgRoleChanged.class)).singleElement().satisfies(e -> {
            assertThat(e.oldRole()).isEqualTo(OrgRole.VIEWER);
            assertThat(e.newRole()).isEqualTo(OrgRole.RESPONDER);
        });
    }

    @Test
    void aProvisionalUserOfAnotherOrgIsNotReused() {
        OrgId a = free(1, 0, 0);
        OrgId b = free(1, 0, 0);
        UserRecord prov = raw(b, OrgRole.VIEWER, UserStatus.ACTIVE, UserSource.PAGED_PROVISIONAL);
        assertThatThrownBy(() -> service.invite(a, SYSTEM, "X", prov.email(), OrgRole.VIEWER, false))
                .satisfies(t -> assertThat(code(t)).isEqualTo("EMAIL_TAKEN"));
    }

    // ---- deactivate / reactivate (USR-010/011/034/042/043, SEAT-038)

    @Test
    void deactivatingReleasesTheSeatAtOnceAndPublishesAnEvent() {
        OrgId org = free(1, 2, 0);
        UserRecord rsp = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        events.clear();
        assertThat(used(org)).isEqualTo(4);
        UserRecord after = service.deactivate(org, SYSTEM, rsp.id());
        assertThat(after.status()).isEqualTo(UserStatus.DEACTIVATED);
        assertThat(used(org)).isEqualTo(3);
        assertThat(service.seatHistory(rsp.id())).singleElement().satisfies(s -> assertThat(s.releasedAt()).isNotNull());
        assertThat(events.of(UserDeactivated.class)).hasSize(1);
        assertThat(events.of(AuditEvent.class)).hasSize(1);
    }

    @Test
    void reactivatingTakesANewSeatAndKeepsHistory() {
        OrgId org = free(1, 1, 0);
        UserRecord rsp = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        service.deactivate(org, SYSTEM, rsp.id());
        events.clear();
        UserRecord after = service.reactivate(org, SYSTEM, rsp.id(), false);
        assertThat(after.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(used(org)).isEqualTo(3);
        assertThat(service.seatHistory(rsp.id())).hasSize(2);
        assertThat(service.seatHistory(rsp.id()).stream().filter(s -> s.releasedAt() == null)).hasSize(1);
        assertThat(events.of(UserReactivated.class)).hasSize(1);
    }

    @Test
    void invalidStateTransitionsAreConflictsWithNoEvents() {
        OrgId org = free(1, 0, 0);
        UserRecord dct = raw(org, OrgRole.RESPONDER, UserStatus.DEACTIVATED);
        UserRecord act = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        UserRecord anon = raw(org, OrgRole.VIEWER, UserStatus.ANONYMISED);
        events.clear();
        assertThatThrownBy(() -> service.deactivate(org, SYSTEM, dct.id())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.reactivate(org, SYSTEM, act.id(), false)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.reactivate(org, SYSTEM, anon.id(), false)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.deactivate(org, SYSTEM, anon.id())).isInstanceOf(ConflictException.class);
        assertThat(reload(anon).status()).isEqualTo(UserStatus.ANONYMISED);
        assertThat(events.all()).isEmpty();
    }

    @Test
    void deactivatingAnInvitedUserReleasesItsPendingSeat() {
        OrgId org = free(1, 0, 0);
        UserRecord inv = service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.RESPONDER, false);
        assertThat(used(org)).isEqualTo(2);
        service.deactivate(org, SYSTEM, inv.id());
        assertThat(used(org)).isEqualTo(1);
    }

    // ---- unknown / foreign users (USR-032/033)

    @Test
    void usersOfOtherOrgsAndUnknownIdsAreNotFound() {
        OrgId a = free(1, 0, 0);
        OrgId b = free(1, 0, 0);
        UserRecord inB = raw(b, OrgRole.VIEWER, UserStatus.ACTIVE);
        UserId unknown = new UserId(UUID.randomUUID());
        for (UserId id : List.of(inB.id(), unknown)) {
            assertThatThrownBy(() -> service.get(a, id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> service.deactivate(a, SYSTEM, id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> service.changeRole(a, SYSTEM, id, OrgRole.VIEWER, false)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> service.updateProfile(a, SYSTEM, id, new ProfileUpdate("x", null, null)))
                    .isInstanceOf(NotFoundException.class);
        }
        assertThat(reload(inB).role()).isEqualTo(OrgRole.VIEWER);
    }

    // ---- profile (USR-007/013/014/027-029/046/047)

    @Test
    void profileEditStoresNameContactsAndExternalIds() {
        OrgId org = free(1, 1, 0);
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        events.clear();
        var contacts = List.of(new ContactMethod(ContactMethodType.EMAIL, "pager@x.io", true),
                new ContactMethod(ContactMethodType.PHONE_SMS, "+14155550123", true),
                new ContactMethod(ContactMethodType.PHONE_VOICE, "+919812345678", false),
                new ContactMethod(ContactMethodType.SLACK, "U123", false));
        UserRecord after = service.updateProfile(org, SYSTEM, u.id(),
                new ProfileUpdate("New Name", contacts, Map.of(ExternalIdType.SLACK, "U123")));
        assertThat(after.name()).isEqualTo("New Name");
        assertThat(after.contactMethods()).isEqualTo(contacts);
        assertThat(after.externalIds()).containsEntry(ExternalIdType.SLACK, "U123");
        assertThat(after.email()).isEqualTo(u.email()); // login id untouched
        assertThat(events.of(UserUpdated.class)).singleElement().satisfies(e -> {
            assertThat(e.name()).isEqualTo("New Name");
            assertThat(e.contactMethodsChanged()).isTrue();
        });
        assertThat(events.of(AuditEvent.class)).singleElement().satisfies(a -> {
            assertThat(a.entityType()).isEqualTo("User");
            assertThat(a.before()).contains(u.name());
            assertThat(a.after()).contains("New Name", "+14155550123");
        });
    }

    @Test
    void invalidContactMethodsLeaveTheUserUnchanged() {
        OrgId org = free(1, 1, 0);
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        events.clear();
        assertThatThrownBy(() -> service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate("Changed",
                List.of(new ContactMethod(ContactMethodType.PHONE_SMS, "(415) 555-0123", false)), null)))
                .isInstanceOf(ValidationException.class);
        assertThat(reload(u).name()).isEqualTo(u.name());
        assertThat(events.all()).isEmpty();
    }

    @Test
    void emptyContactListClearsContactsAndANoOpPublishesNothing() {
        OrgId org = free(1, 1, 0);
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(null,
                List.of(new ContactMethod(ContactMethodType.EMAIL, "p@x.io", true)), null));
        events.clear();
        assertThat(service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(null, List.of(), null)).contactMethods()).isEmpty();
        assertThat(events.of(UserUpdated.class)).hasSize(1);
        events.clear();
        service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(u.name(), List.of(), null));
        assertThat(events.all()).isEmpty();
    }

    @Test
    void anAnonymisedUserCannotBeEdited() {
        OrgId org = free(1, 0, 0);
        UserRecord anon = raw(org, OrgRole.VIEWER, UserStatus.ANONYMISED);
        assertThatThrownBy(() -> service.updateProfile(org, SYSTEM, anon.id(), new ProfileUpdate("x", null, null)))
                .isInstanceOf(ConflictException.class);
    }

    // ---- listing (USR-004/005/006/037/039/040/041/048)

    @Test
    void listIsCursorPagedFiftyByDefaultWithoutDuplicates() {
        OrgId org = free(1, 0, 0);
        for (int i = 0; i < 119; i++) {
            raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        }
        List<Integer> sizes = new ArrayList<>();
        Set<UserId> seen = new HashSet<>();
        String cursor = null;
        do {
            var page = service.list(org, null, null, null, cursor, null);
            sizes.add(page.items().size());
            page.items().forEach(s -> assertThat(seen.add(s.id())).isTrue());
            cursor = page.nextCursor();
        } while (cursor != null);
        assertThat(sizes).containsExactly(50, 50, 20);
    }

    @Test
    void filtersCombine() {
        OrgId org = free(1, 0, 0);
        UserRecord alice = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        service.updateProfile(org, SYSTEM, alice.id(), new ProfileUpdate("Alice Smith", null, null));
        UserRecord alina = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        service.updateProfile(org, SYSTEM, alina.id(), new ProfileUpdate("Alina Jones", null, null));
        raw(org, OrgRole.RESPONDER, UserStatus.DEACTIVATED);
        assertThat(service.list(org, "ali", null, null, null, null).items()).hasSize(2);
        assertThat(service.list(org, "ali", OrgRole.RESPONDER, UserStatus.ACTIVE, null, null).items())
                .extracting(s -> s.id()).containsExactly(alice.id());
        assertThat(service.list(org, null, null, UserStatus.DEACTIVATED, null, null).items()).hasSize(1);
        assertThat(service.list(org, alice.email().toUpperCase(), null, null, null, null).items()).hasSize(1);
    }

    @Test
    void searchTextIsMatchedLiterally() {
        OrgId org = free(1, 0, 0);
        for (String n : new String[] {"o'brien", "a_b", "50%", "plain"}) {
            UserRecord u = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
            service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(n, null, null));
        }
        assertThat(service.list(org, "'", null, null, null, null).items()).extracting(s -> s.name()).containsExactly("o'brien");
        assertThat(service.list(org, "%", null, null, null, null).items()).extracting(s -> s.name()).containsExactly("50%");
        assertThat(service.list(org, "_", null, null, null, null).items()).extracting(s -> s.name()).containsExactly("a_b");
        assertThat(service.list(org, "' OR 1=1 --", null, null, null, null).items()).isEmpty();
    }

    @Test
    void aTamperedOrForeignCursorNeverLeaksAnotherOrg() {
        OrgId a = free(1, 0, 0);
        OrgId b = free(1, 0, 0);
        for (int i = 0; i < 5; i++) {
            raw(b, OrgRole.VIEWER, UserStatus.ACTIVE);
        }
        String foreign = service.list(b, null, null, null, null, 2).nextCursor();
        assertThatThrownBy(() -> service.list(a, null, null, null, "garbage", null)).isInstanceOf(ValidationException.class);
        var page = service.list(a, null, null, null, foreign, null);
        assertThat(page.items()).allSatisfy(s -> assertThat(repoOrg(s.id())).isEqualTo(a));
    }

    private OrgId repoOrg(UserId id) {
        return new OrgId(jdbc.sql("select org_id from app_user where id = ?").params(id.value()).query(UUID.class).single());
    }

    @Test
    void pagingIsStableWhileUsersAreAdded() {
        OrgId org = free(1, 0, 0);
        List<UserId> original = new ArrayList<>();
        original.add(service.list(org, null, null, null, null, null).items().get(0).id());
        for (int i = 0; i < 59; i++) {
            original.add(raw(org, OrgRole.VIEWER, UserStatus.ACTIVE).id());
        }
        var first = service.list(org, null, null, null, null, 20);
        for (int i = 0; i < 10; i++) {
            raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        }
        List<UserId> seen = new ArrayList<>(first.items().stream().map(s -> s.id()).toList());
        String cursor = first.nextCursor();
        while (cursor != null) {
            var page = service.list(org, null, null, null, cursor, 20);
            page.items().forEach(s -> seen.add(s.id()));
            cursor = page.nextCursor();
        }
        assertThat(seen).doesNotHaveDuplicates().containsAll(original);
    }

    @Test
    void invalidPageSizeIsRejected() {
        OrgId org = free(1, 0, 0);
        assertThatThrownBy(() -> service.list(org, null, null, null, null, 0)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.list(org, null, null, null, null, 201)).isInstanceOf(ValidationException.class);
    }

    @Test
    void summaryExposesTheDocumentedFields() {
        OrgId org = free(1, 0, 0);
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        var s = service.get(org, u.id()).toSummary();
        assertThat(s.id()).isEqualTo(u.id());
        assertThat(s.email()).isEqualTo(u.email());
        assertThat(s.orgRole()).isEqualTo(OrgRole.RESPONDER);
        assertThat(s.teamIds()).isEmpty();
        assertThat(s.primaryTeamId()).isNull();
    }

    @Test
    void thereIsNoDeleteOnTheServiceAndTheTableHasOneOrgColumn() {
        assertThat(UserService.class.getDeclaredMethods()).extracting(m -> m.getName())
                .noneMatch(n -> n.startsWith("delete") || n.startsWith("remove"));
        var cols = jdbc.sql("select column_name from information_schema.columns where table_name = 'app_user' and column_name like '%org%'")
                .query(String.class).list();
        assertThat(cols).containsExactlyInAnyOrder("org_id", "org_role");
    }

    @Test
    void actorOfAnInviteIsRecordedInTheAudit() {
        OrgId org = free(1, 0, 0);
        Actor admin = new Actor.UserActor(new UserId(UUID.randomUUID()));
        service.invite(org, admin, "Bob", "bob@acme.io", OrgRole.VIEWER, false);
        assertThat(events.of(AuditEvent.class)).singleElement().satisfies(a -> assertThat(a.actor()).isEqualTo(admin));
    }
}
