package com.firebreak.incident.support;

import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** The part of the service catalog incident uses: which services exist (and are active) in an organisation. */
public final class FakeCatalog {

    private final Set<String> active = new HashSet<>();

    public ServiceId add(OrgId org) {
        ServiceId id = new ServiceId(UUID.randomUUID());
        active.add(org.value() + "/" + id.value());
        return id;
    }

    public ServiceCatalog catalog() {
        return (ServiceCatalog) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ServiceCatalog.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "findAll": {
                    OrgId org = (OrgId) a[0];
                    List<ServiceView> out = new ArrayList<>();
                    for (Object o : (Collection<?>) a[1]) {
                        ServiceId id = (ServiceId) o;
                        if (active.contains(org.value() + "/" + id.value())) {
                            out.add(view(org, id));
                        }
                    }
                    return out;
                }
                case "isActive":
                    return active.contains(((OrgId) a[0]).value() + "/" + ((ServiceId) a[1]).value());
                case "find": {
                    OrgId org = (OrgId) a[0];
                    ServiceId id = (ServiceId) a[1];
                    return active.contains(org.value() + "/" + id.value()) ? Optional.of(view(org, id)) : Optional.empty();
                }
                default:
                    throw new UnsupportedOperationException(m.getName());
            }
        });
    }

    private static ServiceView view(OrgId org, ServiceId id) {
        return new ServiceView(id, org, "svc", "Service", null, null, null, ServiceStatus.ACTIVE, false, 0, Instant.EPOCH, Instant.EPOCH,
                Set.of(), List.of(), List.of(), List.of());
    }
}
