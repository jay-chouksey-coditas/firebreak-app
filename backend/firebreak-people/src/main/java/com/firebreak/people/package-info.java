/**
 * People module. Owns: Incident roles and handovers, on-call lookup, paging and escalation, participants (requirements 5.2).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "People")
package com.firebreak.people;

import org.springframework.modulith.ApplicationModule;