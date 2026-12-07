package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.internal.plan.PlanService;
import com.firebreak.common.ValidationException;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Billing hand-offs. None of these changes the plan: only the provider confirmation does (A1, specs 7). */
@RestController
@RequestMapping("/api/v1/org")
class PlanController {

    record UrlDto(String url) {}

    private final PlanService plans;

    PlanController(PlanService plans) {
        this.plans = plans;
    }

    @Requires(Capability.MANAGE_SEATS_PLAN)
    @PostMapping("/billing/checkout")
    UrlDto checkout(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("plan", "seats"));
        return new UrlDto(plans.checkout(caller.org(), plan(b), b.integer("seats")).toString());
    }

    @Requires(Capability.MANAGE_SEATS_PLAN)
    @GetMapping("/billing/portal")
    UrlDto portal(Caller caller) {
        return new UrlDto(plans.portal(caller.org()).toString());
    }

    /** 202: the request is with the provider; the plan changes when billing confirms. */
    @Requires(Capability.MANAGE_SEATS_PLAN)
    @PutMapping("/plan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void putPlan(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("plan"));
        plans.requestDowngrade(caller.org(), plan(b));
    }

    private static Plan plan(Body b) {
        String raw = b.string("plan");
        if (raw == null) {
            throw new ValidationException("Invalid plan", List.of("plan is required"));
        }
        try {
            return Plan.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Invalid plan", List.of("plan must be FREE or PAID"));
        }
    }
}
