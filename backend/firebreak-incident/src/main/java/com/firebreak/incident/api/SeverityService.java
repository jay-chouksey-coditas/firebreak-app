package com.firebreak.incident.api;

import java.util.List;
import java.util.Optional;

/** Severity definitions of the caller organisation. Reads: any org user. Writes: Admin only. */
public interface SeverityService {

    /** Ordered by rank. Archived severities only when asked for. */
    List<SeverityView> list(boolean includeArchived);

    Optional<SeverityView> find(SeverityId id);

    SeverityView create(SaveSeverity command);

    SeverityView update(SeverityId id, SaveSeverity command);

    /** @throws com.firebreak.common.ConflictException when it is the last active severity */
    SeverityView archive(SeverityId id);

    /** The list must name every active severity exactly once; ranks become 1..n in that order. */
    List<SeverityView> reorder(List<SeverityId> orderedIds);
}
