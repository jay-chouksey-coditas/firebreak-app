package com.firebreak.people.api.spi;

import com.firebreak.people.api.OnCallTool;

/** Pointer into an on-call tool: schedule, policy or service id, plus an optional escalation policy. */
public record OnCallRef(OnCallTool tool, String externalId, String escalationPolicyId) {
}
