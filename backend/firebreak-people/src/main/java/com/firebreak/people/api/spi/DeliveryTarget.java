package com.firebreak.people.api.spi;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.common.UserId;

/** Who a direct channel delivers to. contact is null for PUSH: the channel looks up the web-push registrations of the user. */
public record DeliveryTarget(UserId userId, String name, ContactMethod contact) {
}
