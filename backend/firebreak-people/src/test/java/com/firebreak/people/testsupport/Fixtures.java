package com.firebreak.people.testsupport;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.internal.port.CatalogPort.ServiceRef;
import com.firebreak.people.internal.port.IncidentPort.IncidentInfo;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The test world of test.md 1.5: orgs, users, teams, services and incidents, over the fake ports. */
public final class Fixtures {

    private Fixtures() {}

    /** The caller of the next call, settable by the test. */
    public static final class Ctx implements RequestContext {
        public volatile OrgId org;
        public volatile Actor actor;

        @Override
        public OrgId orgId() {
            return org;
        }

        @Override
        public Actor actor() {
            return actor;
        }
    }

    public static ContactMethod sms(String number) {
        return new ContactMethod(ContactMethodType.PHONE_SMS, number, true);
    }

    public static ContactMethod voice(String number) {
        return new ContactMethod(ContactMethodType.PHONE_VOICE, number, true);
    }

    public static UserId user() {
        return new UserId(UUID.randomUUID());
    }

    public static World world() {
        return new World();
    }

    public static final class World {
        public final Ctx ctx = new Ctx();
        public final OrgId orgA = new OrgId(UUID.randomUUID());
        public final OrgId orgB = new OrgId(UUID.randomUUID());
        public final UserId alice = user(), bob = user(), carol = user(), dan = user(), vera = user(), rita = user(), nick = user(), uma = user(),
                zoe = user();
        public final TeamId teamPay = new TeamId(UUID.randomUUID()), teamLeads = new TeamId(UUID.randomUUID()),
                teamFlat = new TeamId(UUID.randomUUID()), teamEmpty = new TeamId(UUID.randomUUID()), teamPd = new TeamId(UUID.randomUUID());
        public final ServiceId svcPd = new ServiceId(UUID.randomUUID()), svcOg = new ServiceId(UUID.randomUUID()),
                svcGr = new ServiceId(UUID.randomUUID()), svcNone = new ServiceId(UUID.randomUUID()),
                svcBroken = new ServiceId(UUID.randomUUID()), svcOrphan = new ServiceId(UUID.randomUUID());
        public final IncidentId inc1 = new IncidentId(UUID.randomUUID()), incR = new IncidentId(UUID.randomUUID()),
                incRes = new IncidentId(UUID.randomUUID()), incB = new IncidentId(UUID.randomUUID());
        public static final String SECRET_TITLE = "Acquisition leak SECRET-TITLE";

        public final FakeOrgAccess access = new FakeOrgAccess();
        public final FakeDirectory directory = new FakeDirectory(access);
        public final FakeCatalog catalog = new FakeCatalog();
        public final FakeIncidents incidents = new FakeIncidents(directory, access, ctx);
        public final FakePagedParticipation paged = new FakePagedParticipation(directory);

        World() {
            directory.addUser(orgA, alice, "Alice", "alice@example.test", OrgRole.ADMIN, true);
            directory.addUser(orgA, bob, "Bob", "bob@example.test", OrgRole.RESPONDER, true);
            directory.addUser(orgA, carol, "Carol", "carol@example.test", OrgRole.RESPONDER, true);
            directory.addUser(orgA, dan, "Dan", "dan@example.test", OrgRole.RESPONDER, true);
            directory.addUser(orgA, vera, "Vera", "vera@example.test", OrgRole.VIEWER, true);
            directory.addUser(orgA, rita, "Rita", "rita@example.test", OrgRole.RESPONDER, false);
            directory.addUser(orgA, nick, "Nick", "nick@example.test", OrgRole.RESPONDER, true);
            directory.addUser(orgA, uma, "Ümit 山田 🚒", "uma@example.test", OrgRole.RESPONDER, true);
            directory.addUser(orgB, zoe, "Zoe", "zoe@example.test", OrgRole.RESPONDER, true);
            directory.contactMethods(alice, sms("+4915000000001"), voice("+4915000000001"));
            directory.contactMethods(bob, sms("+4915000000002"), voice("+4915000000002"));
            directory.contactMethods(carol, sms("+4915000000003"));
            directory.contactMethods(dan, sms("+4915000000004"), voice("+4915000000004"));
            directory.contactMethods(vera, sms("+4915000000005"));
            directory.contactMethods(rita, sms("+4915000000006"));
            directory.contactMethods(uma, sms("+4915000000007"));
            directory.team(teamPay, orgA, List.of(bob, carol, dan), List.of(carol), List.of(bob), null);
            directory.team(teamLeads, orgA, List.of(carol, dan), List.of(carol), List.of(), null);
            directory.team(teamFlat, orgA, List.of(dan, rita), List.of(), List.of(), null);
            directory.team(teamEmpty, orgA, List.of(), List.of(), List.of(), null);
            directory.team(teamPd, orgA, List.of(bob), List.of(), List.of(), new OnCallRef(OnCallTool.PAGERDUTY, "team-pd-ext", null));
            catalog.add(orgA, new ServiceRef(svcPd, "Payments API", teamPay, new OnCallRef(OnCallTool.PAGERDUTY, "pd-ext", null)));
            catalog.add(orgA, new ServiceRef(svcOg, "Search", teamPay, new OnCallRef(OnCallTool.OPSGENIE, "og-ext", null)));
            catalog.add(orgA, new ServiceRef(svcGr, "Checkout", teamPay, new OnCallRef(OnCallTool.GRAFANA_ONCALL, "gr-ext", null)));
            catalog.add(orgA, new ServiceRef(svcNone, "Reports", teamPay, null));
            catalog.add(orgA, new ServiceRef(svcBroken, "Legacy", teamLeads, new OnCallRef(OnCallTool.PAGERDUTY, "broken-ref", null)));
            catalog.add(orgA, new ServiceRef(svcOrphan, "Orphan", null, null));
            incidents.add(new IncidentInfo(inc1, orgA, 1L, "Checkout latency", "SEV2", false, false, Set.of(svcPd, svcOg)));
            incidents.add(new IncidentInfo(incR, orgA, 2L, SECRET_TITLE, "SEV1", true, false, Set.of(svcPd)), alice, bob);
            incidents.add(new IncidentInfo(incRes, orgA, 3L, "Old outage", "SEV3", false, true, Set.of()));
            incidents.add(new IncidentInfo(incB, orgB, 1L, "Other org", "SEV2", false, false, Set.of()));
            as(alice);
        }

        public void as(UserId user) {
            ctx.org = orgA;
            ctx.actor = new Actor.UserActor(user);
        }

        public void as(OrgId org, UserId user) {
            ctx.org = org;
            ctx.actor = new Actor.UserActor(user);
        }

        public void asSystem() {
            ctx.org = orgA;
            ctx.actor = new Actor.SystemActor("test");
        }
    }
}
