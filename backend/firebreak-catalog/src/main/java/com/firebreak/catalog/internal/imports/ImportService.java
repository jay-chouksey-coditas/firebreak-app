package com.firebreak.catalog.internal.imports;

import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.TeamSummary;
import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.CatalogImport;
import com.firebreak.catalog.api.ImportChange;
import com.firebreak.catalog.api.ImportError;
import com.firebreak.catalog.api.ImportFailedException;
import com.firebreak.catalog.api.ImportRequest;
import com.firebreak.catalog.api.ImportResult;
import com.firebreak.catalog.api.ImportWarning;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceSpec;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.catalog.api.events.ServiceCatalogImported;
import com.firebreak.catalog.internal.domain.ServiceRules;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.catalog.internal.service.CatalogAuthorization;
import com.firebreak.catalog.internal.service.ChangeSet;
import com.firebreak.catalog.internal.service.Outbox;
import com.firebreak.catalog.internal.service.ServiceViews;
import com.firebreak.catalog.internal.service.ServiceWriter;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Bulk import (specs 7.1): the file is the full desired state of every listed service. All-or-nothing, with a dry run,
 * optional prune and idempotent re-import. The work runs in two read-only steps, validate then diff, and only a real
 * run with no errors goes on to write, in one transaction, through the same {@link ServiceWriter} as single edits so
 * the events and audit entries are identical.
 *
 * <p>Name clashes are checked against the final state (pruned services are archived first, renames in the same file
 * are taken into account), and every service is written once to create or update its core fields, once for its
 * runbooks and once for its dependencies, so forward references and cycles need no ordering in the file.
 */
@Service
public class ImportService implements CatalogImport {

    private static final Pattern UUID_TEXT = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final String DEPENDS_ON = "dependsOn";
    private static final String RUNBOOKS = "runbooks";

    private final ServiceRepository repo;
    private final ServiceViews views;
    private final ServiceWriter writer;
    private final CatalogAuthorization authz;
    private final Directory directory;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public ImportService(ServiceRepository repo, ServiceViews views, ServiceWriter writer, CatalogAuthorization authz,
            Directory directory, TransactionOperations tx, ApplicationEventPublisher events, Clock clock) {
        this.repo = repo;
        this.views = views;
        this.writer = writer;
        this.authz = authz;
        this.directory = directory;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
    }

    /** A validated file item. */
    private record Item(int index, String key, ServiceDraft draft, Set<String> dependsOn, List<RunbookLinkDraft> runbooks) {
    }

    /** The outcome of validating and diffing: either errors or the changes to apply. */
    private record Plan(List<ImportError> errors, List<Item> items, Map<String, ServiceView> existing,
            Map<String, ImportChange> changes, List<String> orderedKeys, List<String> pruned) {
    }

    @Override
    public ImportResult importServices(OrgId org, Actor actor, ImportRequest req) {
        authz.requireAdmin(org, actor);
        if (req.services().size() > ImportDocumentParser.MAX_SERVICES) {
            throw new ValidationException("An import may contain at most " + ImportDocumentParser.MAX_SERVICES + " services");
        }
        UUID importId = UUID.randomUUID();
        if (req.dryRun()) {
            Plan plan = plan(org, req);
            return result(importId, true, plan);
        }
        ImportResult result = tx.execute(status -> {
            Plan plan = plan(org, req);
            if (!plan.errors().isEmpty()) {
                return result(importId, false, plan);
            }
            apply(org, actor, importId, plan);
            return result(importId, false, plan);
        });
        if (!result.errors().isEmpty()) {
            throw new ImportFailedException(result);
        }
        return result;
    }

    // ------------------------------------------------------------------ plan

    private Plan plan(OrgId org, ImportRequest req) {
        List<ImportError> errors = new ArrayList<>();
        List<Item> items = new ArrayList<>();
        Map<String, Optional<TeamId>> teamCache = new HashMap<>();
        Set<String> seenKeys = new HashSet<>();
        Map<Integer, String> keysByIndex = new LinkedHashMap<>();

        // 1. validate each item on its own
        List<ServiceSpec> specs = req.services();
        for (int i = 0; i < specs.size(); i++) {
            ServiceSpec s = specs.get(i);
            int index = i;
            String key = s.key();
            keysByIndex.put(i, key);
            List<ImportError> mine = new ArrayList<>();
            check(mine, index, key, () -> ServiceRules.validateKey(key));
            if (key != null && !seenKeys.add(key)) {
                mine.add(new ImportError(index, key, "key", "duplicate key in the file"));
            }
            check(mine, index, key, () -> ServiceRules.validateName(s.name()));
            TeamId team = resolveTeam(org, s.owningTeam(), teamCache);
            if (team == null) {
                mine.add(new ImportError(index, key, "owningTeam", "unknown or archived team"));
            }
            Tier[] tier = new Tier[1];
            check(mine, index, key, () -> tier[0] = Tier.parse(s.tier()));
            OnCallReference[] onCall = new OnCallReference[1];
            check(mine, index, key, () -> onCall[0] = onCall(s));
            List<AlertMatchRule>[] rules = newArray();
            check(mine, index, key, () -> {
                rules[0] = s.alertMatch().stream().map(a -> new AlertMatchRule(a.label(), a.value())).toList();
                ServiceRules.validateRules(rules[0]);
            });
            List<RunbookLinkDraft>[] runbooks = newArray();
            check(mine, index, key, () -> {
                runbooks[0] = s.runbooks().stream().map(r -> new RunbookLinkDraft(null, r.title(), r.url(), r.steps())).toList();
                ServiceRules.validateRunbooks(runbooks[0]);
            });
            Set<String> deps = new LinkedHashSet<>(s.dependsOn());
            if (deps.size() > ServiceRules.MAX_DEPENDENCIES) {
                mine.add(new ImportError(index, key, DEPENDS_ON, "at most " + ServiceRules.MAX_DEPENDENCIES + " dependencies per service"));
            }
            if (key != null && deps.contains(key)) {
                mine.add(new ImportError(index, key, DEPENDS_ON, "a service cannot depend on itself"));
            }
            errors.addAll(mine);
            if (mine.isEmpty()) {
                items.add(new Item(index, key, new ServiceDraft(key, s.name(), team, tier[0], onCall[0],
                        rules[0] == null ? List.of() : rules[0]), deps, runbooks[0] == null ? List.of() : runbooks[0]));
            }
        }

        // 2. cross-checks against the current state
        List<ServiceRow> rows = repo.findEveryone(org);
        List<ServiceView> viewList = views.views(org, rows);
        Map<String, ServiceView> existing = new LinkedHashMap<>();
        Map<ServiceId, ServiceView> byId = new HashMap<>();
        for (ServiceView v : viewList) {
            existing.put(v.key(), v);
            byId.put(v.id(), v);
        }
        Set<String> fileKeys = new HashSet<>();
        specs.forEach(s -> {
            if (s.key() != null) {
                fileKeys.add(s.key());
            }
        });
        List<String> pruned = new ArrayList<>();
        if (req.prune()) {
            existing.values().stream().filter(v -> v.status() == ServiceStatus.ACTIVE && !fileKeys.contains(v.key()))
                    .forEach(v -> pruned.add(v.key()));
        }
        Set<String> prunedSet = new HashSet<>(pruned);

        Map<String, String> nameOwner = new HashMap<>();
        for (ServiceView v : existing.values()) {
            if (v.status() == ServiceStatus.ACTIVE && !fileKeys.contains(v.key()) && !prunedSet.contains(v.key())) {
                nameOwner.put(ServiceRules.nameFold(v.name()), v.key());
            }
        }
        List<Item> valid = new ArrayList<>();
        for (Item it : items) {
            ServiceView ex = existing.get(it.key());
            boolean ok = true;
            if (ex != null && ex.status() == ServiceStatus.ARCHIVED) {
                errors.add(new ImportError(it.index(), it.key(), "key", "belongs to an archived service; restore it first"));
                ok = false;
            }
            String fold = ServiceRules.nameFold(it.draft().name());
            String owner = nameOwner.putIfAbsent(fold, it.key());
            if (owner != null && !owner.equals(it.key())) {
                errors.add(new ImportError(it.index(), it.key(), "name", "name is already used by service " + owner));
                ok = false;
            }
            for (String dep : it.dependsOn()) {
                ServiceView target = existing.get(dep);
                if (fileKeys.contains(dep)) {
                    continue;
                }
                if (target == null) {
                    errors.add(new ImportError(it.index(), it.key(), DEPENDS_ON, "unknown service '" + dep + "'"));
                    ok = false;
                } else if (prunedSet.contains(dep)) {
                    errors.add(new ImportError(it.index(), it.key(), DEPENDS_ON, "service '" + dep + "' is pruned by this import"));
                    ok = false;
                } else if (target.status() == ServiceStatus.ARCHIVED) {
                    errors.add(new ImportError(it.index(), it.key(), DEPENDS_ON, "service '" + dep + "' is archived"));
                    ok = false;
                }
            }
            if (ok) {
                valid.add(it);
            }
        }
        errors.sort((a, b) -> Integer.compare(a.index(), b.index()));

        // 3. diff
        Map<String, ImportChange> changes = new LinkedHashMap<>();
        List<String> orderedKeys = new ArrayList<>();
        if (errors.isEmpty()) {
            for (Item it : valid) {
                orderedKeys.add(it.key());
                ServiceView ex = existing.get(it.key());
                if (ex == null) {
                    changes.put(it.key(), new ImportChange(it.key(), ImportChange.Kind.CREATE, List.of()));
                    continue;
                }
                List<String> changed = new ArrayList<>(ChangeSet.diff(ex, it.draft()));
                if (!depKeys(ex, byId).equals(it.dependsOn())) {
                    changed.add(DEPENDS_ON);
                }
                if (runbooksChanged(ex, it)) {
                    changed.add(RUNBOOKS);
                }
                changes.put(it.key(), new ImportChange(it.key(), changed.isEmpty() ? ImportChange.Kind.UNCHANGED
                        : ImportChange.Kind.UPDATE, changed));
            }
            for (String k : pruned) {
                changes.put(k, new ImportChange(k, ImportChange.Kind.ARCHIVE, List.of()));
            }
        }
        return new Plan(errors, valid, existing, changes, orderedKeys, pruned);
    }

    private static Set<String> depKeys(ServiceView v, Map<ServiceId, ServiceView> byId) {
        Set<String> keys = new HashSet<>();
        for (ServiceId id : v.dependsOn()) {
            ServiceView t = byId.get(id);
            if (t != null) {
                keys.add(t.key());
            }
        }
        return keys;
    }

    private static boolean runbooksChanged(ServiceView ex, Item it) {
        if (ex.runbooks().size() != it.runbooks().size()) {
            return true;
        }
        for (int i = 0; i < it.runbooks().size(); i++) {
            RunbookLink old = ex.runbooks().get(i);
            RunbookLinkDraft d = it.runbooks().get(i);
            if (!old.title().equals(d.title().strip()) || !old.url().equals(d.url())) {
                return true;
            }
        }
        return false;
    }

    private OnCallReference onCall(ServiceSpec s) {
        if (s.onCall() == null) {
            return null;
        }
        OnCallTool tool = null;
        for (OnCallTool t : OnCallTool.values()) {
            if (t.name().equals(s.onCall().tool())) {
                tool = t;
            }
        }
        if (tool == null) {
            throw ServiceRules.invalid("onCall.tool", "must be one of PAGERDUTY, OPSGENIE, GRAFANA_ONCALL");
        }
        OnCallReference ref = new OnCallReference(tool, s.onCall().serviceId(), s.onCall().escalationPolicyId());
        ServiceRules.validateOnCall(ref);
        return ref;
    }

    /** Tries the owning team as a team id first, then by name (G30). Archived teams do not count. */
    private TeamId resolveTeam(OrgId org, String ref, Map<String, Optional<TeamId>> cache) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        return cache.computeIfAbsent(ref, r -> {
            if (UUID_TEXT.matcher(r).matches()) {
                Optional<TeamSummary> byId = directory.team(org, new TeamId(UUID.fromString(r)));
                if (byId.isPresent()) {
                    return byId.filter(t -> !t.archived()).map(TeamSummary::id);
                }
            }
            return directory.findTeamByName(org, r).filter(t -> !t.archived()).map(TeamSummary::id);
        }).orElse(null);
    }

    private static void check(List<ImportError> errors, int index, String key, Runnable validation) {
        try {
            validation.run();
        } catch (ValidationException e) {
            for (String d : e.details().isEmpty() ? List.of("service: " + e.getMessage()) : e.details()) {
                int colon = d.indexOf(": ");
                String field = colon < 0 ? "service" : d.substring(0, colon);
                String message = colon < 0 ? d : d.substring(colon + 2);
                field = field.replace("onCallRef", "onCall").replace("alertMatchRules", "alertMatch");
                errors.add(new ImportError(index, key, field, message));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T>[] newArray() {
        return (List<T>[]) new List<?>[1];
    }

    // ------------------------------------------------------------------ apply

    private void apply(OrgId org, Actor actor, UUID importId, Plan plan) {
        Outbox out = new Outbox();
        Map<String, ServiceView> current = new LinkedHashMap<>(plan.existing());
        Map<String, Item> byKey = new LinkedHashMap<>();
        plan.items().forEach(i -> byKey.put(i.key(), i));

        // free the active-name slot of services about to be renamed, so swaps cannot trip the unique constraint
        List<ServiceId> renaming = new ArrayList<>();
        for (Item it : plan.items()) {
            ImportChange c = plan.changes().get(it.key());
            if (c.kind() == ImportChange.Kind.UPDATE && c.changedFields().contains(ChangeSet.NAME)) {
                renaming.add(current.get(it.key()).id());
            }
        }
        repo.clearActiveNames(org, renaming);

        for (String key : plan.pruned()) {
            current.put(key, writer.archive(org, actor, current.get(key), out));
        }
        for (Item it : plan.items()) {
            ImportChange c = plan.changes().get(it.key());
            if (c.kind() == ImportChange.Kind.CREATE) {
                current.put(it.key(), writer.create(org, actor, it.draft(), Set.of(), it.runbooks(), out));
            } else if (c.kind() == ImportChange.Kind.UPDATE) {
                ServiceView v = current.get(it.key());
                if (!ChangeSet.diff(v, it.draft()).isEmpty()) {
                    v = writer.update(org, actor, v, it.draft(), out);
                }
                if (c.changedFields().contains(RUNBOOKS)) {
                    v = writer.setRunbooks(org, actor, v, it.runbooks(), out);
                }
                current.put(it.key(), v);
            }
        }
        for (Item it : plan.items()) {
            ImportChange c = plan.changes().get(it.key());
            boolean wants = c.kind() == ImportChange.Kind.CREATE ? !it.dependsOn().isEmpty()
                    : c.kind() == ImportChange.Kind.UPDATE && c.changedFields().contains(DEPENDS_ON);
            if (!wants) {
                continue;
            }
            Set<ServiceId> ids = new LinkedHashSet<>();
            for (String dep : it.dependsOn()) {
                ids.add(current.get(dep).id());
            }
            current.put(it.key(), writer.setDependencies(org, actor, current.get(it.key()), ids, out));
        }

        int created = count(plan, ImportChange.Kind.CREATE);
        int updated = count(plan, ImportChange.Kind.UPDATE);
        int archived = count(plan, ImportChange.Kind.ARCHIVE);
        int unchanged = count(plan, ImportChange.Kind.UNCHANGED);
        if (created + updated + archived > 0) {
            out.add(new ServiceCatalogImported(UUID.randomUUID(), org, Instant.now(clock), actor, importId, created, updated,
                    archived, unchanged));
        }
        out.flushTo(events);
    }

    private static int count(Plan plan, ImportChange.Kind kind) {
        return (int) plan.changes().values().stream().filter(c -> c.kind() == kind).count();
    }

    private static ImportResult result(UUID importId, boolean dryRun, Plan plan) {
        List<ImportChange> changes = new ArrayList<>();
        for (String k : plan.orderedKeys()) {
            changes.add(plan.changes().get(k));
        }
        for (String k : plan.pruned()) {
            if (plan.changes().containsKey(k)) {
                changes.add(plan.changes().get(k));
            }
        }
        ImportResult.Counts counts = new ImportResult.Counts(count(plan, ImportChange.Kind.CREATE),
                count(plan, ImportChange.Kind.UPDATE), count(plan, ImportChange.Kind.ARCHIVE),
                count(plan, ImportChange.Kind.UNCHANGED));
        return new ImportResult(importId, dryRun, changes, plan.errors(), List.<ImportWarning>of(), counts);
    }
}
