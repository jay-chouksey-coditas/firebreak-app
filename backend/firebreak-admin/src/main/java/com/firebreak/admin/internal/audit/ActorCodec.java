package com.firebreak.admin.internal.audit;

import com.firebreak.common.Actor;
import com.firebreak.common.UserId;
import java.util.UUID;

/** Stores an {@link Actor} as a type and a reference (user id, component or source): ids only, no personal data. */
final class ActorCodec {

    private ActorCodec() {}

    static String type(Actor actor) {
        return switch (actor) {
            case Actor.UserActor u -> "USER";
            case Actor.SystemActor s -> "SYSTEM";
            case Actor.IntegrationActor i -> "INTEGRATION";
        };
    }

    static String ref(Actor actor) {
        return switch (actor) {
            case Actor.UserActor u -> u.userId().value().toString();
            case Actor.SystemActor s -> s.component();
            case Actor.IntegrationActor i -> i.source();
        };
    }

    static Actor decode(String type, String ref) {
        return switch (type) {
            case "USER" -> new Actor.UserActor(new UserId(UUID.fromString(ref)));
            case "SYSTEM" -> new Actor.SystemActor(ref);
            case "INTEGRATION" -> new Actor.IntegrationActor(ref);
            default -> throw new IllegalStateException("unknown actor type " + type);
        };
    }
}
