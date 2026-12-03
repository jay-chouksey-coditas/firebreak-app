/**
 * Status Page module. Owns: Public status page: components, public incident updates and email subscribers (FR-COM-04).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Status Page")
package com.firebreak.statuspage;

import org.springframework.modulith.ApplicationModule;