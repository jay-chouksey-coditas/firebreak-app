/**
 * Catalog module. Owns: Service catalog: services, owning teams, dependencies and runbook links (FR-PPL-05, FR-ADM-02).
 * <p>
 * Other modules may use only the {@code api} package. Everything else is private to this module.
 */
@ApplicationModule(displayName = "Catalog")
package com.firebreak.catalog;

import org.springframework.modulith.ApplicationModule;