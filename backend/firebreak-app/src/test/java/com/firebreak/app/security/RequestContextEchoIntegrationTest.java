package com.firebreak.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.app.AppIntegrationTest;
import com.firebreak.common.Actor;
import com.firebreak.common.RequestContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** TC-APP-CTX-020: over 1,000 interleaved real requests, each response names its own caller. */
@Import(RequestContextEchoIntegrationTest.Echo.class)
class RequestContextEchoIntegrationTest extends AppIntegrationTest {

    @RestController
    static class Echo {
        private final ObjectProvider<RequestContext> context;

        Echo(ObjectProvider<RequestContext> context) {
            this.context = context;
        }

        @GetMapping("/api/v1/_test/whoami")
        String whoami() {
            RequestContext c = context.getObject();
            String who = c.actor() instanceof Actor.UserActor u ? "user:" + u.userId().value() : c.actor().toString();
            return c.orgId().value() + "|" + who;
        }
    }

    @Autowired
    ObjectProvider<RequestContext> requestContext;

    @Test
    void theContextBeanIsTheSecurityImplementationAndIsUnique() {
        assertThat(requestContext.stream().toList()).hasSize(1).first().isInstanceOf(SecurityRequestContext.class);
    }

    @Test
    void concurrentRequestsNeverLeakBetweenCallers() throws Exception {
        TestOrg a = signUpOrg();
        TestOrg b = signUpOrg();
        String tokenA = sessionOf(a);
        String tokenB = sessionOf(b);
        String expectedA = a.org().value() + "|user:" + a.admin().value();
        String expectedB = b.org().value() + "|user:" + b.admin().value();

        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                boolean first = i % 2 == 0;
                results.add(pool.submit(() -> {
                    Resp r = get("/api/v1/_test/whoami", first ? tokenA : tokenB);
                    return r.status() == 200 && r.body().equals(first ? expectedA : expectedB);
                }));
            }
            for (Future<Boolean> f : results) {
                assertThat(f.get()).isTrue();
            }
        }
    }
}
