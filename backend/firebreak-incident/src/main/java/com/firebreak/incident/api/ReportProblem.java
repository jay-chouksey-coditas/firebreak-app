package com.firebreak.incident.api;

import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Set;

/** A manual "Report a problem" (decision C2). {@code reportedBy} defaults to the caller when it is a user. */
public record ReportProblem(String title, String text, Set<ServiceId> affectedServiceIds, Instant detectedAt, UserId reportedBy) {
}
