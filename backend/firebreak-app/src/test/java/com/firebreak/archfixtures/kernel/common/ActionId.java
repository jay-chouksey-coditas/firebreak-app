package com.firebreak.archfixtures.kernel.common;

import java.util.UUID;

/** Violates: a module-specific id inside common. */
public record ActionId(UUID value) {}
