/**
 * Context module. Owns: Current-state summary, impact, evidence, hypotheses and recent changes (requirements 5.3).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Context")
package com.firebreak.context;

import org.springframework.modulith.ApplicationModule;