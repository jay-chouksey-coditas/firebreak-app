/**
 * Actions module. Owns: Live actions, checklists and follow-up actions (requirements 5.5).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Actions")
package com.firebreak.actions;

import org.springframework.modulith.ApplicationModule;