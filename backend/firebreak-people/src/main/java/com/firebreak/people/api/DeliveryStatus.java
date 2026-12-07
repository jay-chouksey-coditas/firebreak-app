package com.firebreak.people.api;

/** Outcome of one delivery attempt. UNDELIVERED is a late failure reported by a provider after OK. */
public enum DeliveryStatus {
    OK, DELIVERED, FAILED, UNDELIVERED
}
