package com.firebreak.app.stream;

import com.firebreak.common.ValidationException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** A stream topic: {@code incident:<uuid>} or {@code org:<uuid>}. */
public record Topic(Kind kind, UUID id) {

    public enum Kind {
        INCIDENT("incident"),
        ORG("org");

        private final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }

        public String prefix() {
            return prefix;
        }
    }

    static final int MAX_LENGTH = 64;
    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    public Topic {
        if (kind == null || id == null) {
            throw new IllegalArgumentException("kind and id are required");
        }
    }

    public static Topic incident(UUID id) {
        return new Topic(Kind.INCIDENT, id);
    }

    public static Topic org(UUID id) {
        return new Topic(Kind.ORG, id);
    }

    /** @throws ValidationException for anything but a well-formed topic */
    public static Topic parse(String text) {
        if (text == null || text.length() > MAX_LENGTH) {
            throw invalid();
        }
        int colon = text.indexOf(':');
        if (colon <= 0) {
            throw invalid();
        }
        String prefix = text.substring(0, colon);
        String id = text.substring(colon + 1);
        if (!UUID_FORM.matcher(id).matches()) {
            throw invalid();
        }
        for (Kind k : Kind.values()) {
            if (k.prefix.equals(prefix)) {
                return new Topic(k, UUID.fromString(id));
            }
        }
        throw invalid();
    }

    private static ValidationException invalid() {
        return new ValidationException("Invalid topic", List.of("topics: each topic must be incident:<id> or org:<id>"));
    }

    public String wire() {
        return kind.prefix + ":" + id;
    }

    @Override
    public String toString() {
        return wire();
    }
}
