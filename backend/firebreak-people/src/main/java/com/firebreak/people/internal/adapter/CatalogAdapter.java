package com.firebreak.people.internal.adapter;

import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.ResponderSuggestions;
import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.api.ServiceContact;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.internal.port.CatalogPort;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/** CatalogPort over catalog.api. */
@Component
class CatalogAdapter implements CatalogPort {

    private final ServiceCatalog catalog;
    private final ResponderSuggestions suggestions;

    CatalogAdapter(ServiceCatalog catalog, ResponderSuggestions suggestions) {
        this.catalog = catalog;
        this.suggestions = suggestions;
    }

    static OnCallRef toRef(OnCallReference r) {
        return r == null || r.tool() == null ? null
                : new OnCallRef(OnCallTool.valueOf(r.tool().name()), r.externalServiceId(), r.escalationPolicyId());
    }

    @Override
    public Optional<ServiceRef> service(OrgId org, ServiceId id) {
        return catalog.find(org, id).map(s -> new ServiceRef(s.id(), s.name(), s.owningTeamId(), toRef(s.onCallRef())));
    }

    @Override
    public List<ServiceId> relatedServices(OrgId org, ServiceId id) {
        return suggestions.contactsFor(org, Set.of(id), ResponderSuggestions.MAX_DEPTH).stream()
                .map(ServiceContact::serviceId).filter(s -> !s.equals(id)).toList();
    }
}
