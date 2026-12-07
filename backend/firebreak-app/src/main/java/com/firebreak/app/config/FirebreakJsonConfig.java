package com.firebreak.app.config;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.firebreak.common.Actor;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.module.SimpleModule;

/**
 * The JSON contract shared by every module: plain-UUID ids, discriminated {@link Actor}s,
 * UTC ISO-8601 timestamps, and tolerant readers (unknown fields ignored).
 */
@Configuration(proxyBeanMethods = false)
public class FirebreakJsonConfig {

    /** Adds a {@code type} discriminator to {@link Actor}. Kept here so common stays free of Jackson. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = Actor.UserActor.class, name = "USER"),
        @JsonSubTypes.Type(value = Actor.SystemActor.class, name = "SYSTEM"),
        @JsonSubTypes.Type(value = Actor.IntegrationActor.class, name = "INTEGRATION")
    })
    interface ActorMixin {}

    @Bean
    public SimpleModule firebreakJsonModule() {
        SimpleModule module = new SimpleModule("firebreak-common");
        IdJson.registerAll(module);
        InstantJson.register(module);
        module.setMixInAnnotation(Actor.class, ActorMixin.class);
        return module;
    }

    @Bean
    public JsonMapperBuilderCustomizer firebreakJsonMapperCustomizer() {
        return builder -> builder
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
}
