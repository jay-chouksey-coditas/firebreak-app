package com.firebreak.admin.internal.audit;

import com.firebreak.admin.api.spi.AuditEntryRef;
import com.firebreak.admin.api.spi.AuditVisibilityFilter;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Appends every {@link AuditEvent} to its organisation's hash chain and lists entries for admins. Admin audits
 * nothing on other modules' behalf: each module publishes an AuditEvent for its own changes.
 */
@Service
public class AuditService {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    /** One page of entries; {@code nextCursor} is null on the last page. */
    public record AuditPage(List<AuditEntryView> items, String nextCursor) {}

    private final AuditStore store;
    private final Pseudonymiser pseudonymiser;
    private final TransactionOperations tx;
    private final Clock clock;
    private final ObjectProvider<AuditVisibilityFilter> visibilityFilter;

    public AuditService(AuditStore store, Pseudonymiser pseudonymiser, TransactionOperations tx, Clock clock,
            ObjectProvider<AuditVisibilityFilter> visibilityFilter) {
        this.store = store;
        this.pseudonymiser = pseudonymiser;
        this.tx = tx;
        this.clock = clock;
        this.visibilityFilter = visibilityFilter;
    }

    /**
     * Appends the event to its organisation's chain.
     *
     * @return false if an event with the same id was already stored (redelivery is harmless)
     */
    public boolean append(AuditEvent event) {
        OrgId org = event.orgId();
        return Boolean.TRUE.equals(tx.execute(status -> {
            store.ensureHead(org);
            AuditStore.ChainHead head = store.lockHead(org); // serialises appends for this org
            if (store.existsEvent(org, event.eventId())) {
                return false;
            }
            Instant recordedAt = AuditChain.storedPrecision(Instant.now(clock));
            Instant occurredAt = AuditChain.storedPrecision(event.occurredAt());
            Optional<UserId> user = personalSubject(event);
            String before = user.isPresent() ? pseudonymiser.pseudonymise(org, user.get(), event.before()) : event.before();
            String after = user.isPresent() ? pseudonymiser.pseudonymise(org, user.get(), event.after()) : event.after();

            var fields = new AuditChain.Fields(org, event.eventId(), event.actor(), event.entityType(),
                    event.entityId(), event.action(), before, after, occurredAt, recordedAt);
            String hash = AuditChain.hash(head.lastHash(), fields);
            store.insert(new AuditEntry(UUID.randomUUID(), org, head.nextSeq(), event.eventId(), event.actor(),
                    event.entityType(), event.entityId(), event.action(), before, after, occurredAt, recordedAt,
                    head.lastHash(), hash));
            store.advanceHead(org, hash, head.nextSeq() + 1);
            return true;
        }));
    }

    /** User payloads carry personal data (B4); they are recognised by entity type and a user-id entity id. */
    private static Optional<UserId> personalSubject(AuditEvent e) {
        if (!"User".equals(e.entityType())) {
            return Optional.empty();
        }
        try {
            return Optional.of(new UserId(UUID.fromString(e.entityId())));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("User audit event needs the user id as entityId", ex);
        }
    }

    /** Newest first, filtered, with entries the viewer must not see (restricted incidents) left out. */
    public AuditPage page(OrgId org, UserId viewer, AuditQuery query, String cursorToken, Integer requestedSize) {
        int size = requestedSize == null ? DEFAULT_PAGE_SIZE : requestedSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ValidationException("Invalid page size", List.of("size must be between 1 and " + MAX_PAGE_SIZE));
        }
        AuditVisibilityFilter filter = visibilityFilter.getIfAvailable();
        AuditStore.Cursor cursor = decodeCursor(cursorToken);
        List<AuditEntry> visible = new ArrayList<>();
        boolean more = false;
        // The filter can hide rows, so keep reading batches until the page is full or the data ends.
        while (visible.size() <= size) {
            List<AuditEntry> batch = store.find(org, query, cursor, size + 1);
            for (AuditEntry e : batch) {
                cursor = new AuditStore.Cursor(e.occurredAt(), e.id());
                if (filter == null || filter.visible(org, viewer, ref(e))) {
                    visible.add(e);
                    if (visible.size() > size) {
                        break;
                    }
                }
            }
            if (batch.size() < size + 1) {
                break;
            }
        }
        if (visible.size() > size) {
            more = true;
            visible = new ArrayList<>(visible.subList(0, size));
        }
        List<AuditEntryView> views = visible.stream().map(e -> view(org, e)).toList();
        String next = more ? encodeCursor(visible.get(visible.size() - 1)) : null;
        return new AuditPage(views, next);
    }

    /** Recomputes the whole chain of an organisation. */
    public AuditChain.VerifyResult verify(OrgId org) {
        List<AuditEntry> entries = store.chain(org);
        Optional<AuditStore.PurgeCheckpoint> cp = store.checkpoint(org);
        if (cp.isEmpty()) {
            return AuditChain.verify(entries);
        }
        if (!entries.isEmpty() && entries.get(0).seq() != cp.get().lastSeq() + 1) {
            return new AuditChain.VerifyResult(false, entries.get(0).seq(), "entries missing after the purge checkpoint");
        }
        return AuditChain.verify(entries, cp.get().lastHash());
    }

    private static AuditEntryRef ref(AuditEntry e) {
        return new AuditEntryRef(e.entityType(), e.entityId(), null);
    }

    private AuditEntryView view(OrgId org, AuditEntry e) {
        return new AuditEntryView(e.id(), e.actor(), e.entityType(), e.entityId(), e.action(),
                pseudonymiser.restore(org, e.before()), pseudonymiser.restore(org, e.after()), e.occurredAt(),
                e.recordedAt(), e.prevHash(), e.hash());
    }

    private static String encodeCursor(AuditEntry last) {
        String raw = last.occurredAt() + "|" + last.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static AuditStore.Cursor decodeCursor(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8).split("\\|");
            return new AuditStore.Cursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException e) {
            throw new ValidationException("Invalid cursor", List.of("cursor is not valid"));
        }
    }
}
