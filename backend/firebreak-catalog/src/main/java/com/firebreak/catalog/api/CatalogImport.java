package com.firebreak.catalog.api;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;

/** Bulk import of the catalog (FR-ADM-02). Admin only; all-or-nothing. */
public interface CatalogImport {

    /**
     * Validates and, unless {@code dryRun}, applies the file as the desired state of every listed service.
     * A dry run with errors returns them in the result. A real run with errors throws {@link ImportFailedException}
     * and applies nothing.
     */
    ImportResult importServices(OrgId org, Actor actor, ImportRequest req);
}
