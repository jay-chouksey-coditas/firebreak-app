/**
 * Reporting module. Owns: Incident insights: counts, MTTx trends and follow-up completion (requirements 5.7).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Reporting")
package com.firebreak.reporting;

import org.springframework.modulith.ApplicationModule;