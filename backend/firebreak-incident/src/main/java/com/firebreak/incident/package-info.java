/**
 * Incident module. Owns: Declaring incidents, lifecycle states, severities, incident types, triage items and alerts (requirements 5.1).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Incident")
package com.firebreak.incident;

import org.springframework.modulith.ApplicationModule;