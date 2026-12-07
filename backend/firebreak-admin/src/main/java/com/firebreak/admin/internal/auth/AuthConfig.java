package com.firebreak.admin.internal.auth;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AuthConfig {

    /** Ten attempts a minute per client address and email (the database lockout is the shared backstop). */
    @Bean
    LoginRateLimiter loginRateLimiter(Clock clock) {
        return new LoginRateLimiter(clock, 10, Duration.ofMinutes(1));
    }
}
