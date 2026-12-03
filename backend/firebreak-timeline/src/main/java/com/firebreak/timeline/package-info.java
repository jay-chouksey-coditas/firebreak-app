/**
 * Timeline module. Owns: Automatic incident timeline and key timestamps (FR-DOC-01 to FR-DOC-04).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Timeline")
package com.firebreak.timeline;

import org.springframework.modulith.ApplicationModule;