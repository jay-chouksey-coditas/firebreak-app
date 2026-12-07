package com.firebreak.catalog.internal.domain;

import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Pure value rules of a service (specs 3.1, 3.2). No I/O. Problems are {@link ValidationException}s whose details read {@code field: message}. */
public final class ServiceRules {

    public static final Pattern KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    public static final int MAX_NAME = 100;
    public static final int MAX_EXTERNAL_ID = 200;
    public static final int MAX_DEPENDENCIES = 100;
    public static final int MAX_RUNBOOKS = 20;
    public static final int MAX_ALERT_RULES = 20;
    public static final int MAX_LABEL_KEY = 100;
    public static final int MAX_LABEL_VALUE = 200;
    public static final int MAX_TITLE = 200;

    private ServiceRules() {}

    public static ValidationException invalid(String field, String message) {
        return new ValidationException("Invalid service", List.of(field + ": " + message));
    }

    public static String normalizeName(String name) {
        return name == null ? null : name.strip();
    }

    /** The case-insensitive uniqueness form of a name. */
    public static String nameFold(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    public static void validateKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw invalid("key", "must match " + KEY.pattern());
        }
    }

    public static void validateName(String rawName) {
        String name = normalizeName(rawName);
        if (name == null || name.isEmpty() || name.length() > MAX_NAME) {
            throw invalid("name", "must be 1 to " + MAX_NAME + " characters");
        }
    }

    /** Validates everything in a draft except runbooks. {@code creating} makes the key required and checked. */
    public static void validateDraft(ServiceDraft d, boolean creating) {
        if (creating) {
            validateKey(d.key());
        }
        validateName(d.name());
        if (d.owningTeamId() == null) {
            throw invalid("owningTeamId", "is required");
        }
        validateOnCall(d.onCallRef());
        validateRules(d.alertMatchRules());
    }

    public static void validateOnCall(OnCallReference ref) {
        if (ref == null) {
            return;
        }
        if (ref.tool() == null) {
            throw invalid("onCallRef.tool", "is required");
        }
        String id = ref.externalServiceId();
        if (id == null || id.isEmpty() || id.length() > MAX_EXTERNAL_ID) {
            throw invalid("onCallRef.externalServiceId", "must be 1 to " + MAX_EXTERNAL_ID + " characters");
        }
        if (ref.escalationPolicyId() != null && ref.escalationPolicyId().length() > MAX_EXTERNAL_ID) {
            throw invalid("onCallRef.escalationPolicyId", "must be at most " + MAX_EXTERNAL_ID + " characters");
        }
    }

    public static void validateRules(List<AlertMatchRule> rules) {
        if (rules.size() > MAX_ALERT_RULES) {
            throw invalid("alertMatchRules", "at most " + MAX_ALERT_RULES + " rules per service");
        }
        Set<AlertMatchRule> seen = new HashSet<>();
        for (int i = 0; i < rules.size(); i++) {
            AlertMatchRule r = rules.get(i);
            String at = "alertMatchRules[" + i + "]";
            if (r == null || r.labelKey() == null || r.labelKey().isEmpty() || r.labelKey().length() > MAX_LABEL_KEY) {
                throw invalid(at + ".labelKey", "must be 1 to " + MAX_LABEL_KEY + " characters");
            }
            if (r.labelValue() == null || r.labelValue().isEmpty() || r.labelValue().length() > MAX_LABEL_VALUE) {
                throw invalid(at + ".labelValue", "must be 1 to " + MAX_LABEL_VALUE + " characters");
            }
            if (!seen.add(r)) {
                throw invalid(at, "duplicate rule " + r.labelKey() + "=" + r.labelValue());
            }
        }
    }

    /** Link count, titles and URLs. {@code steps} is rejected until v1 (FR-ACT-07). */
    public static void validateRunbooks(List<RunbookLinkDraft> links) {
        if (links.size() > MAX_RUNBOOKS) {
            throw invalid("runbooks", "at most " + MAX_RUNBOOKS + " links per service");
        }
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < links.size(); i++) {
            RunbookLinkDraft l = links.get(i);
            String at = "runbooks[" + i + "]";
            String title = l == null || l.title() == null ? null : l.title().strip();
            if (title == null || title.isEmpty() || title.length() > MAX_TITLE) {
                problems.add(at + ".title: must be 1 to " + MAX_TITLE + " characters");
            }
            if (l == null) {
                continue;
            }
            RunbookUrlPolicy.problem(l.url()).ifPresent(p -> problems.add(at + ".url: " + p));
            if (!l.steps().isEmpty()) {
                problems.add(at + ".steps: not supported yet");
            }
        }
        if (!problems.isEmpty()) {
            throw new ValidationException("Invalid service", problems);
        }
    }
}
