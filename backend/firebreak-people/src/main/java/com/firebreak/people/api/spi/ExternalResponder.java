package com.firebreak.people.api.spi;

/** A responder as an on-call tool names it. Email and name may be missing. */
public record ExternalResponder(String externalId, String name, String email) {
}
