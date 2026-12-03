/**
 * PIR module. Owns: Post-incident reviews and the searchable incident archive (FR-DOC-05 to FR-DOC-11).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "PIR")
package com.firebreak.pir;

import org.springframework.modulith.ApplicationModule;