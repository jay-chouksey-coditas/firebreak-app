package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.ServiceView;
import com.firebreak.common.ServiceId;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** The before/after JSON of a service in an {@code AuditEvent} (NFR-07): ids as plain strings, no personal data. */
final class AuditJson {

    private AuditJson() {}

    static String of(JsonMapper json, ServiceView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id().value().toString());
        m.put("key", v.key());
        m.put("name", v.name());
        m.put("owningTeamId", v.owningTeamId().value().toString());
        m.put("tier", v.tier() == null ? null : v.tier().name());
        if (v.onCallRef() == null) {
            m.put("onCallRef", null);
        } else {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("tool", v.onCallRef().tool().name());
            o.put("externalServiceId", v.onCallRef().externalServiceId());
            o.put("escalationPolicyId", v.onCallRef().escalationPolicyId());
            m.put("onCallRef", o);
        }
        m.put("status", v.status().name());
        m.put("ownerMissing", v.ownerMissing());
        m.put("version", v.version());
        m.put("dependsOn", v.dependsOn().stream().map(ServiceId::value).map(Object::toString).sorted().toList());
        m.put("runbooks", v.runbooks().stream().map(l -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", l.id().value().toString());
            r.put("title", l.title());
            r.put("url", l.url());
            r.put("position", l.position());
            return r;
        }).toList());
        m.put("alertMatchRules", v.alertMatchRules().stream().map(a -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("labelKey", a.labelKey());
            r.put("labelValue", a.labelValue());
            return r;
        }).toList());
        return json.writeValueAsString(m);
    }
}
