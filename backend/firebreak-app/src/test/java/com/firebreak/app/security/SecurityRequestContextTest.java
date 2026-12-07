package com.firebreak.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/** TC-APP-CTX-001..003, 010, 020: the request context is exactly the authenticated caller, per thread. */
class SecurityRequestContextTest {

    private final SecurityRequestContext context = new SecurityRequestContext();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(FirebreakAuthentication a) {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(a);
        SecurityContextHolder.setContext(ctx);
    }

    @Test
    void sessionUserIsTheActorOfItsOrg() {
        OrgId org = new OrgId(UUID.randomUUID());
        UserId user = new UserId(UUID.randomUUID());
        signIn(new FirebreakAuthentication(org, new Actor.UserActor(user), AuthMethod.SESSION, OrgRole.RESPONDER, false));

        assertThat(context.orgId()).isEqualTo(org);
        assertThat(context.actor()).isEqualTo(new Actor.UserActor(user));
    }

    @Test
    void apiKeyIsAnIntegrationActor() {
        OrgId org = new OrgId(UUID.randomUUID());
        signIn(new FirebreakAuthentication(org, new Actor.IntegrationActor("api-key:abc"), AuthMethod.API_KEY, OrgRole.ADMIN, false));

        assertThat(context.actor()).isEqualTo(new Actor.IntegrationActor("api-key:abc"));
        assertThat(context.orgId()).isEqualTo(org);
    }

    @Test
    void outsideAnAuthenticatedRequestItFailsLoudly() {
        assertThatThrownBy(context::orgId).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(context::actor).isInstanceOf(IllegalStateException.class).hasMessage("No request context");
    }

    @Test
    void concurrentCallersNeverSeeEachOther() throws Exception {
        OrgId orgA = new OrgId(UUID.randomUUID());
        OrgId orgB = new OrgId(UUID.randomUUID());
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                OrgId mine = i % 2 == 0 ? orgA : orgB;
                UserId user = new UserId(UUID.randomUUID());
                Callable<Boolean> task = () -> {
                    signIn(new FirebreakAuthentication(mine, new Actor.UserActor(user), AuthMethod.SESSION, OrgRole.VIEWER, false));
                    try {
                        Thread.yield();
                        return context.orgId().equals(mine) && context.actor().equals(new Actor.UserActor(user));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                };
                results.add(pool.submit(task));
            }
            for (Future<Boolean> f : results) {
                assertThat(f.get()).isTrue();
            }
        }
    }
}
