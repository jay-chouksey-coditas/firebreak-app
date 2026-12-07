package com.firebreak.people.testsupport;

import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.people.internal.port.CatalogPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class FakeCatalog implements CatalogPort {

    private final Map<ServiceId, ServiceRef> services = new ConcurrentHashMap<>();
    private final Map<ServiceId, OrgId> orgs = new ConcurrentHashMap<>();
    private final Map<ServiceId, List<ServiceId>> related = new ConcurrentHashMap<>();

    public void add(OrgId org, ServiceRef ref) {
        services.put(ref.id(), ref);
        orgs.put(ref.id(), org);
    }

    public void related(ServiceId id, ServiceId... others) {
        related.put(id, List.of(others));
    }

    @Override
    public Optional<ServiceRef> service(OrgId org, ServiceId id) {
        return Optional.ofNullable(services.get(id)).filter(s -> org.equals(orgs.get(id)));
    }

    @Override
    public List<ServiceId> relatedServices(OrgId org, ServiceId id) {
        return related.getOrDefault(id, List.of());
    }
}
