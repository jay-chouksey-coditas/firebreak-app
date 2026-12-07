package com.firebreak.catalog.internal.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.ImportChange;
import com.firebreak.catalog.api.ImportError;
import com.firebreak.catalog.api.ImportResult;
import com.firebreak.catalog.api.ImportWarning;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.RunbookLinkId;
import com.firebreak.catalog.api.ServiceAlertMatchRules;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServicePage;
import com.firebreak.catalog.api.ServiceSummary;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Request and response bodies of the catalog REST API. Ids are plain UUID strings, enums are upper-case names. */
final class ServiceRequests {

    private ServiceRequests() {
    }

    // ------------------------------------------------------------------ requests

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OnCallBody(String tool, String externalServiceId, String escalationPolicyId) {
        OnCallReference toApi() {
            OnCallTool t = null;
            if (tool != null) {
                try {
                    t = OnCallTool.valueOf(tool);
                } catch (IllegalArgumentException e) {
                    throw invalid("onCallRef.tool: must be one of PAGERDUTY, OPSGENIE, GRAFANA_ONCALL");
                }
            }
            return new OnCallReference(t, externalServiceId, escalationPolicyId);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AlertRuleBody(String labelKey, String labelValue) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RunbookBody(UUID id, String title, String url, List<String> steps) {
        RunbookLinkDraft toApi() {
            return new RunbookLinkDraft(id == null ? null : new RunbookLinkId(id), title, url, steps);
        }
    }

    /** Create and update body. {@code key} is ignored on update; dependsOn and runbooks only apply on create. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ServiceBody(String key, String name, UUID owningTeamId, String tier, OnCallBody onCallRef,
            List<AlertRuleBody> alertMatchRules, List<UUID> dependsOn, List<RunbookBody> runbooks) {

        ServiceDraft toDraft() {
            List<AlertMatchRule> rules = alertMatchRules == null ? List.of()
                    : alertMatchRules.stream().map(r -> new AlertMatchRule(r.labelKey(), r.labelValue())).toList();
            return new ServiceDraft(key, name, owningTeamId == null ? null : new TeamId(owningTeamId), Tier.parse(tier),
                    onCallRef == null ? null : onCallRef.toApi(), rules);
        }

        Set<ServiceId> dependencies() {
            return toIds(dependsOn);
        }

        List<RunbookLinkDraft> runbookDrafts() {
            return runbooks == null ? List.of() : runbooks.stream().map(RunbookBody::toApi).toList();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DependenciesBody(List<UUID> dependsOn) {
        Set<ServiceId> ids() {
            if (dependsOn == null) {
                throw invalid("dependsOn: is required");
            }
            return toIds(dependsOn);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RunbooksBody(List<RunbookBody> runbooks) {
        List<RunbookLinkDraft> drafts() {
            if (runbooks == null) {
                throw invalid("runbooks: is required");
            }
            return runbooks.stream().map(RunbookBody::toApi).toList();
        }
    }

    private static Set<ServiceId> toIds(List<UUID> ids) {
        Set<ServiceId> out = new LinkedHashSet<>();
        if (ids != null) {
            for (UUID id : ids) {
                if (id == null) {
                    throw invalid("dependsOn: must not contain null");
                }
                out.add(new ServiceId(id));
            }
        }
        return out;
    }

    static ValidationException invalid(String detail) {
        return new ValidationException("Invalid request", List.of(detail));
    }

    // ------------------------------------------------------------------ responses

    record RunbookDto(UUID id, String title, String url, int position, List<String> steps) {
        static RunbookDto of(RunbookLink l) {
            return new RunbookDto(l.id().value(), l.title(), l.url(), l.position(), l.steps());
        }
    }

    record OnCallDto(String tool, String externalServiceId, String escalationPolicyId) {
        static OnCallDto of(OnCallReference r) {
            return r == null ? null : new OnCallDto(r.tool() == null ? null : r.tool().name(), r.externalServiceId(),
                    r.escalationPolicyId());
        }
    }

    record ServiceDto(UUID id, String key, String name, UUID owningTeamId, String tier, OnCallDto onCallRef,
            String status, boolean ownerMissing, long version, Instant createdAt, Instant updatedAt,
            List<UUID> dependsOn, List<RunbookDto> runbooks, List<AlertRuleBody> alertMatchRules, List<String> warnings) {

        static ServiceDto of(ServiceView v) {
            return new ServiceDto(v.id().value(), v.key(), v.name(), v.owningTeamId() == null ? null : v.owningTeamId().value(),
                    v.tier() == null ? null : v.tier().name(), OnCallDto.of(v.onCallRef()), v.status().name(),
                    v.ownerMissing(), v.version(), v.createdAt(), v.updatedAt(),
                    v.dependsOn().stream().map(ServiceId::value).sorted().toList(),
                    v.runbooks().stream().map(RunbookDto::of).toList(),
                    v.alertMatchRules().stream().map(r -> new AlertRuleBody(r.labelKey(), r.labelValue())).toList(),
                    v.warnings());
        }
    }

    record SummaryDto(UUID id, String key, String name, UUID owningTeamId, String tier, String status, boolean ownerMissing) {
        static SummaryDto of(ServiceSummary s) {
            return new SummaryDto(s.id().value(), s.key(), s.name(), s.owningTeamId() == null ? null : s.owningTeamId().value(),
                    s.tier() == null ? null : s.tier().name(), s.status().name(), s.ownerMissing());
        }
    }

    record PageDto(List<SummaryDto> items, long total, int page, int size) {
        static PageDto of(ServicePage p) {
            return new PageDto(p.items().stream().map(SummaryDto::of).toList(), p.total(), p.page(), p.size());
        }
    }

    record RulesDto(UUID serviceId, List<AlertRuleBody> rules) {
        static RulesDto of(ServiceAlertMatchRules r) {
            return new RulesDto(r.serviceId().value(),
                    r.rules().stream().map(x -> new AlertRuleBody(x.labelKey(), x.labelValue())).toList());
        }
    }

    record ImportDto(UUID importId, boolean dryRun, List<ImportChange> changes, List<ImportError> errors,
            List<ImportWarning> warnings, ImportResult.Counts counts) {
        static ImportDto of(ImportResult r) {
            return new ImportDto(r.importId(), r.dryRun(), r.changes(), r.errors(), r.warnings(), r.counts());
        }
    }
}
