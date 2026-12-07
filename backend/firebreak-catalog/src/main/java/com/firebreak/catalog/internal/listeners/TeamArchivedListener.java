package com.firebreak.catalog.internal.listeners;

import com.firebreak.admin.api.events.TeamArchived;
import com.firebreak.catalog.internal.service.OwnerMissingService;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** The only event catalog consumes (specs 6): an archived team leaves its services without a valid owner. */
@Component
class TeamArchivedListener {

    private final OwnerMissingService owners;

    TeamArchivedListener(OwnerMissingService owners) {
        this.owners = owners;
    }

    @ApplicationModuleListener
    void on(TeamArchived event) {
        owners.flag(event.orgId(), event.teamId());
    }
}
