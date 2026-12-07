package com.firebreak.common;

import java.util.Objects;

/** Who did something: a user, an internal component, or an external integration. Ids only, no personal data. */
public sealed interface Actor permits Actor.UserActor, Actor.SystemActor, Actor.IntegrationActor {

    record UserActor(UserId userId) implements Actor {
        public UserActor {
            Objects.requireNonNull(userId, "userId");
        }
    }

    record SystemActor(String component) implements Actor {
        public SystemActor {
            component = requireText(component, "component");
        }
    }

    record IntegrationActor(String source) implements Actor {
        public IntegrationActor {
            source = requireText(source, "source");
        }
    }

    private static String requireText(String v, String name) {
        Objects.requireNonNull(v, name);
        if (v.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return v;
    }
}
