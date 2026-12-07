package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.CatalogAdmin;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.util.List;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Implements {@link CatalogAdmin}: checks rights first, then runs the change in one transaction and publishes its
 * events (and audit) once the writes have succeeded. A failed attempt publishes nothing.
 */
@Service
public class CatalogAdminService implements CatalogAdmin {

    private final ServiceRepository repo;
    private final ServiceViews views;
    private final ServiceWriter writer;
    private final CatalogAuthorization authz;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;

    public CatalogAdminService(ServiceRepository repo, ServiceViews views, ServiceWriter writer, CatalogAuthorization authz,
            TransactionOperations tx, ApplicationEventPublisher events) {
        this.repo = repo;
        this.views = views;
        this.writer = writer;
        this.authz = authz;
        this.tx = tx;
        this.events = events;
    }

    @Override
    public ServiceView create(OrgId org, Actor actor, ServiceDraft draft) {
        return create(org, actor, draft, Set.of(), List.of());
    }

    @Override
    public ServiceView create(OrgId org, Actor actor, ServiceDraft draft, Set<ServiceId> dependsOn,
            List<RunbookLinkDraft> runbooks) {
        authz.requireAdmin(org, actor);
        return inTx(out -> writer.create(org, actor, draft, dependsOn == null ? Set.of() : dependsOn,
                runbooks == null ? List.of() : runbooks, out));
    }

    @Override
    public ServiceView update(OrgId org, Actor actor, ServiceId id, ServiceDraft draft, long expectedVersion) {
        authz.requireAdmin(org, actor);
        return inTx(out -> {
            ServiceView before = loadWritable(org, id, expectedVersion);
            return writer.update(org, actor, before, draft, out);
        });
    }

    @Override
    public void archive(OrgId org, Actor actor, ServiceId id) {
        authz.requireAdmin(org, actor);
        inTx(out -> writer.archive(org, actor, load(org, id), out));
    }

    @Override
    public void restore(OrgId org, Actor actor, ServiceId id) {
        authz.requireAdmin(org, actor);
        inTx(out -> writer.restore(org, actor, load(org, id), out));
    }

    @Override
    public void setDependencies(OrgId org, Actor actor, ServiceId id, Set<ServiceId> dependsOn, long expectedVersion) {
        authz.requireAnyLinkRight(org, actor);
        inTx(out -> {
            ServiceView before = load(org, id);
            authz.requireLinkEditor(org, actor, before.owningTeamId());
            requireWritable(before, expectedVersion);
            return writer.setDependencies(org, actor, before, dependsOn == null ? Set.of() : dependsOn, out);
        });
    }

    @Override
    public void setRunbooks(OrgId org, Actor actor, ServiceId id, List<RunbookLinkDraft> links, long expectedVersion) {
        authz.requireAnyLinkRight(org, actor);
        inTx(out -> {
            ServiceView before = load(org, id);
            authz.requireLinkEditor(org, actor, before.owningTeamId());
            requireWritable(before, expectedVersion);
            return writer.setRunbooks(org, actor, before, links == null ? List.of() : links, out);
        });
    }

    // ------------------------------------------------------------------ helpers

    private <T> T inTx(java.util.function.Function<Outbox, T> work) {
        return tx.execute(status -> {
            Outbox out = new Outbox();
            T result = work.apply(out);
            out.flushTo(events);
            return result;
        });
    }

    private ServiceView load(OrgId org, ServiceId id) {
        ServiceRow row = repo.find(org, id).orElseThrow(() -> new NotFoundException("Service not found"));
        return views.view(org, row);
    }

    private ServiceView loadWritable(OrgId org, ServiceId id, long expectedVersion) {
        ServiceView v = load(org, id);
        requireWritable(v, expectedVersion);
        return v;
    }

    /** Archived services accept no edits except restore (G12); a stale version is a conflict (I8). */
    private static void requireWritable(ServiceView v, long expectedVersion) {
        if (v.status() == ServiceStatus.ARCHIVED) {
            throw ConflictException.withCode("SERVICE_ARCHIVED", "The service is archived; restore it first");
        }
        if (v.version() != expectedVersion) {
            throw ConflictException.withCode("VERSION_CONFLICT", "The service was changed by someone else; reload and retry");
        }
    }
}
