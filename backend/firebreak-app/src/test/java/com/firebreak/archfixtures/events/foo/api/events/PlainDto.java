package com.firebreak.archfixtures.events.foo.api.events;

/** Violates: not an event, but lives in api.events. */
public record PlainDto(String name) {}
