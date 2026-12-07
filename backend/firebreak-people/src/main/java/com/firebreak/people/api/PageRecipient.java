package com.firebreak.people.api;

import com.firebreak.common.UserId;

/** Who a page went to. userId is null for a responder shown by name only. */
public record PageRecipient(UserId userId, String displayName, String externalRef) {
}
