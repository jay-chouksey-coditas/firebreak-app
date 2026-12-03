/**
 * Shared kernel used by every Firebreak module: ids, base types, domain events and errors.
 * <p>
 * Keep this small. Anything specific to one product area belongs in that area's module.
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN, displayName = "Common")
package com.firebreak.common;

import org.springframework.modulith.ApplicationModule;
