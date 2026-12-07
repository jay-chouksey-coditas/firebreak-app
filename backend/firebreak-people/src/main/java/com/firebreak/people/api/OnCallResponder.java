package com.firebreak.people.api;

import com.firebreak.common.UserId;
import java.time.Instant;

/** Someone on call. userId is null when the email matches no Firebreak user. */
public record OnCallResponder(UserId userId, String name, String email, int level, Instant until) {
}
