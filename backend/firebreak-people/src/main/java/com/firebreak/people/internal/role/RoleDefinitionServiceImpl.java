package com.firebreak.people.internal.role;

import com.firebreak.admin.api.Capability;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.NewRoleDefinition;
import com.firebreak.people.api.RoleDefinition;
import com.firebreak.people.api.RoleDefinitionChanges;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.api.RoleDefinitionService;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.Locks;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.port.OrgAccessPort;
import java.text.Normalizer;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Role definitions (FR-PPL-01, FR-ADM-01). The built-ins are seeded on first access under a per-organisation lock, so
 * ten parallel first reads still leave four rows. Role changes publish an AuditEvent only; no feature event.
 */
@Service
public class RoleDefinitionServiceImpl implements RoleDefinitionService {

    public static final int NAME_MAX = 120;
    public static final int DESCRIPTION_MAX = 2000;

    private final RoleDefinitionRepository roles;
    private final OrgAccessPort access;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;
    private final Locks locks = new Locks(64);

    public RoleDefinitionServiceImpl(RoleDefinitionRepository roles, OrgAccessPort access, Caller caller, UnitOfWork uow,
            AuditRecorder audit, Clock clock) {
        this.roles = roles;
        this.access = access;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    private void require(OrgId org, Capability capability, String what) {
        if (caller.present() && !access.can(org, caller.actor(), capability)) {
            throw new ForbiddenException("You do not have permission to " + what);
        }
    }

    /** Makes sure the four built-ins exist for the organisation. Safe to call concurrently and repeatedly. */
    public void seed(OrgId org) {
        if (BuiltInRoles.ALL.stream().allMatch(d -> roles.byKey(org, d.key()).isPresent())) {
            return;
        }
        locks.run(org, () -> uow.run(out -> {
            for (BuiltInRoles.Def d : BuiltInRoles.ALL) {
                if (roles.byKey(org, d.key()).isPresent()) {
                    continue;
                }
                RoleDefinition r = new RoleDefinition(new RoleDefinitionId(UUID.randomUUID()), org, d.key(), d.name(), d.description(), true,
                        d.sortOrder(), false);
                if (roles.insert(r, clock.instant())) {
                    audit.record(out, org, Caller.SYSTEM, AuditRecorder.ROLE_DEFINITION, r.id().value(), AuditEvent.Action.CREATED, null, json(r));
                }
            }
            return null;
        }));
    }

    /** The role of the organisation, or NotFound (also for another organisation). Seeds first. */
    public RoleDefinition require(OrgId org, RoleDefinitionId id) {
        seed(org);
        return roles.byId(id).filter(r -> r.orgId().equals(org)).orElseThrow(() -> new NotFoundException("Role not found"));
    }

    /** Non-archived roles in display order, without an access check (for the incident role slots). */
    public List<RoleDefinition> activeRoles(OrgId org) {
        seed(org);
        return roles.list(org, false);
    }

    /** The built-in or custom role with that key. */
    public RoleDefinition requireKey(OrgId org, String key) {
        seed(org);
        return roles.byKey(org, key).orElseThrow(() -> new NotFoundException("Role not found"));
    }

    @Override
    public List<RoleDefinition> list(OrgId org, boolean includeArchived) {
        require(org, Capability.VIEW_INCIDENTS, "view roles");
        seed(org);
        return roles.list(org, includeArchived);
    }

    @Override
    public RoleDefinition create(OrgId org, NewRoleDefinition def) {
        require(org, Capability.CONFIGURE_ORG, "configure roles");
        if (def == null) {
            throw new ValidationException("Request is invalid", List.of("body: is required"));
        }
        String name = name(def.name());
        String description = description(def.description());
        seed(org);
        String key = slug(name);
        return locks.with(org, () -> uow.run(out -> {
            if (roles.byKey(org, key).isPresent()) {
                throw new ConflictException("A role with the key " + key + " already exists");
            }
            RoleDefinition r = new RoleDefinition(new RoleDefinitionId(UUID.randomUUID()), org, key, name, description, false,
                    def.sortOrder() != null ? def.sortOrder() : roles.nextSortOrder(org), false);
            if (!roles.insert(r, clock.instant())) {
                throw new ConflictException("A role with the key " + key + " already exists");
            }
            audit.record(out, org, caller.actorOrSystem(), AuditRecorder.ROLE_DEFINITION, r.id().value(), AuditEvent.Action.CREATED, null, json(r));
            return r;
        }));
    }

    @Override
    public RoleDefinition update(RoleDefinitionId id, RoleDefinitionChanges changes) {
        OrgId org = caller.org();
        require(org, Capability.CONFIGURE_ORG, "configure roles");
        if (changes == null) {
            throw new ValidationException("Request is invalid", List.of("body: is required"));
        }
        RoleDefinition before = require(org, id);
        if (changes.key() != null && !changes.key().equals(before.key())) {
            throw new ValidationException("Request is invalid", List.of("key: cannot be changed"));
        }
        String name = changes.name() == null ? before.name() : name(changes.name());
        String description = changes.description() == null ? before.description() : description(changes.description());
        RoleDefinition after = new RoleDefinition(before.id(), org, before.key(), name, description, before.builtIn(),
                changes.sortOrder() == null ? before.sortOrder() : changes.sortOrder(), before.archived());
        return uow.run(out -> {
            roles.update(after, clock.instant());
            audit.record(out, org, caller.actor(), AuditRecorder.ROLE_DEFINITION, id.value(), AuditEvent.Action.UPDATED, json(before), json(after));
            return after;
        });
    }

    @Override
    public void archive(RoleDefinitionId id) {
        OrgId org = caller.org();
        require(org, Capability.CONFIGURE_ORG, "configure roles");
        RoleDefinition before = require(org, id);
        if (before.builtIn()) {
            throw new ConflictException("Built-in roles cannot be archived");
        }
        if (before.archived()) {
            return;
        }
        RoleDefinition after = new RoleDefinition(before.id(), org, before.key(), before.name(), before.description(), false, before.sortOrder(), true);
        uow.run(out -> {
            roles.update(after, clock.instant());
            audit.record(out, org, caller.actor(), AuditRecorder.ROLE_DEFINITION, id.value(), AuditEvent.Action.UPDATED, json(before), json(after));
            return null;
        });
    }

    static String name(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("Request is invalid", List.of("name: must not be blank"));
        }
        if (raw.strip().length() > NAME_MAX) {
            throw new ValidationException("Request is invalid", List.of("name: must be at most " + NAME_MAX + " characters"));
        }
        return raw.strip();
    }

    static String description(String raw) {
        String d = raw == null ? "" : raw.strip();
        if (d.length() > DESCRIPTION_MAX) {
            throw new ValidationException("Request is invalid", List.of("description: must be at most " + DESCRIPTION_MAX + " characters"));
        }
        return d;
    }

    /** Lower-case, accents folded, runs of other characters become one dash. Names with no letters or digits get a random key. */
    static String slug(String name) {
        String folded = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String s = folded.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return s.isEmpty() ? "role-" + UUID.randomUUID().toString().substring(0, 8) : s;
    }

    static Map<String, Object> json(RoleDefinition r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.id().value().toString());
        m.put("key", r.key());
        m.put("name", r.name());
        m.put("description", r.description());
        m.put("builtIn", r.builtIn());
        m.put("sortOrder", r.sortOrder());
        m.put("archived", r.archived());
        return m;
    }
}
