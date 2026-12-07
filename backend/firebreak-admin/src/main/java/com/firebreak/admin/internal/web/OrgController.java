package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.Entitlements;
import com.firebreak.admin.api.Feature;
import com.firebreak.admin.api.OrgSettings;
import com.firebreak.admin.api.OrgSettingsQuery;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.admin.internal.auth.AccountService;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.admin.internal.org.RetentionService;
import com.firebreak.admin.internal.plan.EntitlementTable;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.common.ValidationException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Sign-up, organisation settings, entitlements and retention (specs 7). */
@RestController
@RequestMapping("/api/v1")
class OrgController {

    record SignedUp(UUID orgId, UUID userId) {}

    record OrgDto(UUID id, String name, String timezone, List<String> workingDays, String plan, Integer purchasedSeats) {}

    record EntitlementsDto(String plan, Map<Feature, Boolean> features, int maxStatusPages, int maxAuditRetentionDays) {}

    record RetentionDto(Integer incidentDataRetentionDays, int auditRetentionDays) {}

    private final AccountService accounts;
    private final OrgService orgs;
    private final OrgSettingsQuery settings;
    private final RetentionService retention;
    private final Entitlements entitlements;

    OrgController(AccountService accounts, OrgService orgs, OrgSettingsQuery settings, RetentionService retention,
            Entitlements entitlements) {
        this.entitlements = entitlements;
        this.accounts = accounts;
        this.orgs = orgs;
        this.settings = settings;
        this.retention = retention;
    }

    /** Creates a FREE organisation and its first Admin (AC1). */
    @Public
    @PostMapping("/orgs")
    @ResponseStatus(HttpStatus.CREATED)
    SignedUp signUp(@RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("orgName", "name", "email", "password"));
        UserRecord admin = accounts.signUp(b.string("orgName"), b.string("name"), b.string("email"), b.string("password"));
        return new SignedUp(admin.orgId().value(), admin.id().value());
    }

    @Authenticated
    @GetMapping("/org")
    OrgDto get(Caller caller) {
        return dto(caller);
    }

    /** Name and time zone only: working days, plan and seats are not editable here (G4, A1). */
    @Requires(Capability.CONFIGURE_ORG)
    @PatchMapping("/org")
    OrgDto patch(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "timezone"));
        orgs.update(caller.org(), caller.actor(), new OrgService.SettingsUpdate(b.string("name"), b.string("timezone")));
        return dto(caller);
    }

    @Authenticated
    @GetMapping("/org/entitlements")
    EntitlementsDto entitlements(Caller caller) {
        Plan plan = entitlements.planOf(caller.org());
        Map<Feature, Boolean> features = new EnumMap<>(Feature.class);
        for (Feature f : Feature.values()) {
            features.put(f, entitlements.has(caller.org(), f));
        }
        return new EntitlementsDto(plan.name(), features, entitlements.maxStatusPages(caller.org()),
                EntitlementTable.maxAuditRetentionDays(plan));
    }

    @Requires(Capability.CONFIGURE_ORG)
    @GetMapping("/org/retention")
    RetentionDto getRetention(Caller caller) {
        return retentionDto(retention.get(caller.org()));
    }

    @Requires(Capability.CONFIGURE_ORG)
    @PutMapping("/org/retention")
    RetentionDto putRetention(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("incidentDataRetentionDays", "auditRetentionDays"));
        Integer audit = b.integer("auditRetentionDays");
        if (audit == null) {
            throw new ValidationException("Invalid retention", List.of("auditRetentionDays is required"));
        }
        return retentionDto(retention.put(caller.org(), caller.actor(), b.integer("incidentDataRetentionDays"), audit));
    }

    private OrgDto dto(Caller caller) {
        OrgSettings s = settings.settings(caller.org());
        var o = orgs.get(caller.org());
        return new OrgDto(caller.org().value(), s.name(), s.timeZone().getId(),
                s.workingDays().stream().sorted().map(Enum::name).toList(), o.plan().name(), o.purchasedSeats());
    }

    private static RetentionDto retentionDto(RetentionPolicy p) {
        return new RetentionDto(p.incidentDataRetentionDays(), p.auditRetentionDays());
    }
}
