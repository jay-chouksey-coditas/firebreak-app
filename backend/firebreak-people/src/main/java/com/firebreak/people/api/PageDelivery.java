package com.firebreak.people.api;

import java.time.Instant;

public record PageDelivery(PageChannel channel, String recipient, Instant attemptedAt, DeliveryStatus result, String error) {
}
