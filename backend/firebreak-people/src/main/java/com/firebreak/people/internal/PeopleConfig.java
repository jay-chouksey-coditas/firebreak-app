package com.firebreak.people.internal;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Wiring of the people module: SPI timeout, the dispatch executor and the escalation schedule. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class PeopleConfig {

    /** Every OnCallProvider and DirectPageChannel call runs under this timeout (NFR-04: 3 s). */
    @Bean
    SpiTimeouts peopleSpiTimeouts(@Value("${firebreak.people.spi-timeout:PT3S}") Duration timeout) {
        return new SpiTimeouts(timeout);
    }

    /** Pages are dispatched on virtual threads so a slow tool never queues the pages of other incidents (NFR-04). */
    @Bean(name = "pagingExecutor", destroyMethod = "")
    Executor pagingExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
