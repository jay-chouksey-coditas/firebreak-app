/**
 * Comms module. Owns: Internal status updates, templates, update cadence and stakeholder subscriptions (requirements 5.4).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Comms")
package com.firebreak.comms;

import org.springframework.modulith.ApplicationModule;