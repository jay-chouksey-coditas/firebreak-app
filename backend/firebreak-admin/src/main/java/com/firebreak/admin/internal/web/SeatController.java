package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.user.UserService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Seat usage: plan, seats used, the limit that applies, counts by role and who holds a seat now (specs 7). */
@RestController
@RequestMapping("/api/v1/seats")
class SeatController {

    record SeatDto(UUID userId, String type, Instant takenAt) {}

    record SeatsDto(String plan, int used, Integer limit, Integer purchased, Map<String, Integer> byRole, List<SeatDto> seats) {}

    private final UserService users;

    SeatController(UserService users) {
        this.users = users;
    }

    @Requires(Capability.MANAGE_SEATS_PLAN)
    @GetMapping
    SeatsDto seats(Caller caller) {
        var s = users.seats(caller.org());
        Map<String, Integer> byRole = new LinkedHashMap<>();
        for (OrgRole r : OrgRole.values()) {
            byRole.put(r.name(), s.byRole().getOrDefault(r, 0));
        }
        List<SeatDto> seats = users.openSeats(caller.org()).stream()
                .map(r -> new SeatDto(r.user().value(), r.type().name(), r.takenAt())).toList();
        return new SeatsDto(s.plan().name(), s.used(), s.limit(), s.purchased(), byRole, seats);
    }
}
