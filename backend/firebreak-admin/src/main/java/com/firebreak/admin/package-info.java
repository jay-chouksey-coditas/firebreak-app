/**
 * Admin module. Owns: Organisation settings, users and teams, access control, seats and API keys (requirements 5.8).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Admin")
package com.firebreak.admin;

import org.springframework.modulith.ApplicationModule;