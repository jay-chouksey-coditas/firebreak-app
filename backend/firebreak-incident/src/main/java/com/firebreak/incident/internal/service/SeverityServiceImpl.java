package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.SaveSeverity;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityService;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.events.SeverityDefinitionsChanged;
import com.firebreak.incident.api.ConfigChange;
import com.firebreak.incident.internal.persistence.SeverityRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Severity definitions (FR-DEC-03, FR-ADM-01): any org user reads, Admins write; at least one stays active. */
@Service
public class SeverityServiceImpl implements SeverityService {

    private static final int MAX_EXAMPLES = 20;

    private final SeverityRepository repo;
    private final AccessPolicy access;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;

    public SeverityServiceImpl(SeverityRepository repo, AccessPolicy access, Caller caller, UnitOfWork uow, AuditRecorder audit,
            Clock clock) {
        this.repo = repo;
        this.access = access;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public List<SeverityView> list(boolean includeArchived) {
        access.require(caller.org(), caller.actor(), Capability.VIEW_INCIDENTS);
        return repo.list(caller.org(), includeArchived);
    }

    @Override
    public Optional<SeverityView> find(SeverityId id) {
        access.require(caller.org(), caller.actor(), Capability.VIEW_INCIDENTS);
        return repo.find(caller.org(), id);
    }

    @Override
    public SeverityView create(SaveSeverity c) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        String key = Check.required("key", c == null ? null : c.key(), 32);
        String name = Check.required("name", c.name(), 100);
        String definition = c.definition() == null ? "" : Check.optional("definition", c.definition(), 2000);
        List<String> examples = examples(c.examples());
        if (c.rank() != null && c.rank() < 1) {
            throw Check.invalid("rank: must be 1 or more");
        }
        return uow.run(out -> {
            if (repo.keyExists(org, key)) {
                throw ConflictException.withCode("SEVERITY_KEY_TAKEN", "A severity with this key already exists");
            }
            int rank = c.rank() != null ? c.rank() : repo.nextRank(org);
            if (c.rank() != null && repo.rankUsed(org, rank)) {
                throw ConflictException.withCode("SEVERITY_RANK_TAKEN", "This rank is already used by another severity");
            }
            SeverityView v = new SeverityView(new SeverityId(UUID.randomUUID()), key, name, rank, definition == null ? "" : definition,
                    examples, Boolean.TRUE.equals(c.pirRequired()), true);
            Instant now = clock.instant();
            repo.insert(org, v, now);
            out.add(changed(org, actor, v.id(), ConfigChange.CREATED, now));
            audit.record(out, org, actor, AuditRecorder.SEVERITY, v.id().value(), AuditEvent.Action.CREATED, null, json(v));
            return v;
        });
    }

    @Override
    public SeverityView update(SeverityId id, SaveSeverity c) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        String name = Check.required("name", c == null ? null : c.name(), 100);
        String definition = c.definition() == null ? null : Check.optional("definition", c.definition(), 2000);
        List<String> examples = c.examples() == null ? null : examples(c.examples());
        return uow.run(out -> {
            SeverityView before = repo.find(org, id).orElseThrow(() -> new NotFoundException("Severity not found"));
            SeverityView after = new SeverityView(id, before.key(), name, before.rank(),
                    c.definition() == null ? before.definition() : (definition == null ? "" : definition),
                    examples == null ? before.examples() : examples, c.pirRequired() == null ? before.pirRequired() : c.pirRequired(),
                    before.active());
            if (after.equals(before)) {
                return before;
            }
            Instant now = clock.instant();
            repo.update(org, after, now);
            out.add(changed(org, actor, id, ConfigChange.UPDATED, now));
            audit.record(out, org, actor, AuditRecorder.SEVERITY, id.value(), AuditEvent.Action.UPDATED, json(before), json(after));
            return after;
        });
    }

    @Override
    public SeverityView archive(SeverityId id) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        return uow.run(out -> {
            repo.lockAll(org);
            SeverityView before = repo.find(org, id).orElseThrow(() -> new NotFoundException("Severity not found"));
            if (!before.active()) {
                return before;
            }
            if (repo.countActive(org) <= 1) {
                throw ConflictException.withCode("LAST_ACTIVE_SEVERITY", "At least one severity must stay active");
            }
            SeverityView after = new SeverityView(id, before.key(), before.name(), before.rank(), before.definition(),
                    before.examples(), before.pirRequired(), false);
            Instant now = clock.instant();
            repo.update(org, after, now);
            out.add(changed(org, actor, id, ConfigChange.ARCHIVED, now));
            audit.record(out, org, actor, AuditRecorder.SEVERITY, id.value(), AuditEvent.Action.UPDATED, json(before), json(after));
            return after;
        });
    }

    @Override
    public List<SeverityView> reorder(List<SeverityId> orderedIds) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        if (orderedIds == null || orderedIds.isEmpty()) {
            throw Check.invalid("order: list every active severity");
        }
        return uow.run(out -> {
            repo.lockAll(org);
            List<SeverityView> all = repo.list(org, true);
            Set<SeverityId> active = new HashSet<>();
            all.stream().filter(SeverityView::active).forEach(s -> active.add(s.id()));
            if (new HashSet<>(orderedIds).size() != orderedIds.size() || !active.equals(new HashSet<>(orderedIds))) {
                throw Check.invalid("order: must list every active severity exactly once");
            }
            List<SeverityView> before = repo.list(org, false);
            Instant now = clock.instant();
            repo.negateRanks(org);
            int rank = 1;
            for (SeverityId id : orderedIds) {
                repo.setRank(org, id, rank++, now);
            }
            for (SeverityView s : all) {
                if (!s.active()) {
                    repo.setRank(org, s.id(), rank++, now);
                }
            }
            List<SeverityView> after = repo.list(org, false);
            if (!after.equals(before)) {
                out.add(changed(org, actor, null, ConfigChange.REORDERED, now));
                Map<String, Object> b = new LinkedHashMap<>();
                Map<String, Object> a = new LinkedHashMap<>();
                before.forEach(s -> b.put(s.key(), s.rank()));
                after.forEach(s -> a.put(s.key(), s.rank()));
                audit.record(out, org, actor, AuditRecorder.SEVERITY, org.value(), AuditEvent.Action.UPDATED, b, a);
            }
            return after;
        });
    }

    private static List<String> examples(List<String> in) {
        if (in == null) {
            return List.of();
        }
        if (in.size() > MAX_EXAMPLES) {
            throw Check.invalid("examples: at most " + MAX_EXAMPLES + " entries");
        }
        List<String> out = new ArrayList<>();
        for (String e : in) {
            String t = Check.optional("examples", e, 500);
            if (t != null) {
                out.add(t);
            }
        }
        return out;
    }

    private SeverityDefinitionsChanged changed(OrgId org, Actor actor, SeverityId id, ConfigChange change, Instant now) {
        return new SeverityDefinitionsChanged(UUID.randomUUID(), org, now, actor, id, change);
    }

    static Map<String, Object> json(SeverityView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id().value().toString());
        m.put("key", v.key());
        m.put("name", v.name());
        m.put("rank", v.rank());
        m.put("definition", v.definition());
        m.put("examples", v.examples());
        m.put("pirRequired", v.pirRequired());
        m.put("active", v.active());
        return m;
    }
}
