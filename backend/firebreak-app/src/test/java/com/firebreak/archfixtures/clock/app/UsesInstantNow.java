package com.firebreak.archfixtures.clock.app;

/** Violates: reads the wall clock directly. */
public class UsesInstantNow { java.time.Instant when() { return java.time.Instant.now(); } }
