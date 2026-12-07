package com.firebreak.people.internal.settings;

import com.firebreak.admin.api.Capability;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.api.PeopleSettingsService;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.Locks;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.port.OrgAccessPort;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Paging and fatigue settings (specs 3.6, decision D2): channels [PUSH, SMS, VOICE], 5 min ack timeout, fatigue off by default.
 * A new organisation simply has no row and reads the defaults. Bounds are the plan decision G-46.
 */
@Service
public class PeopleSettingsServiceImpl implements PeopleSettingsService {

    public static final Duration MIN_ACK_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration MAX_ACK_TIMEOUT = Duration.ofHours(1);
    public static final Duration MIN_FATIGUE = Duration.ofMinutes(15);
    private static final Set<PageChannel> DIRECT = EnumSet.of(PageChannel.PUSH, PageChannel.SLACK, PageChannel.SMS, PageChannel.VOICE);

    private final PeopleSettingsRepository settings;
    private final OrgAccessPort access;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;
    private final Locks locks = new Locks(32);

    public PeopleSettingsServiceImpl(PeopleSettingsRepository settings, OrgAccessPort access, Caller caller, UnitOfWork uow, AuditRecorder audit,
            Clock clock) {
        this.settings = settings;
        this.access = access;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    /** The settings without an access check, for paging and sweeping. */
    public PeopleSettings current(OrgId org) {
        return settings.find(org).orElseGet(PeopleSettings::defaults);
    }

    @Override
    public PeopleSettings get(OrgId org) {
        if (caller.present() && !access.can(org, caller.actor(), Capability.ACT_IN_INCIDENT)) {
            throw new ForbiddenException("You do not have permission to view these settings");
        }
        return current(org);
    }

    @Override
    public PeopleSettings update(OrgId org, PeopleSettings s) {
        if (caller.present() && !access.can(org, caller.actor(), Capability.CONFIGURE_ORG)) {
            throw new ForbiddenException("You do not have permission to change these settings");
        }
        validate(s);
        return locks.with(org, () -> uow.run(out -> {
            PeopleSettings before = current(org);
            settings.save(org, s, clock.instant());
            audit.record(out, org, caller.actorOrSystem(), AuditRecorder.SETTINGS, org.value(), AuditEvent.Action.UPDATED, json(before), json(s));
            return s;
        }));
    }

    static void validate(PeopleSettings s) {
        if (s == null) {
            throw new ValidationException("Request is invalid", List.of("body: is required"));
        }
        List<String> problems = new ArrayList<>();
        if (s.defaultDirectChannels().isEmpty()) {
            problems.add("defaultDirectChannels: must not be empty");
        }
        if (s.defaultDirectChannels().stream().distinct().count() != s.defaultDirectChannels().size()) {
            problems.add("defaultDirectChannels: must not contain duplicates");
        }
        if (!DIRECT.containsAll(s.defaultDirectChannels())) {
            problems.add("defaultDirectChannels: only PUSH, SLACK, SMS and VOICE are allowed");
        }
        Duration t = s.directAckTimeout();
        if (t == null || t.compareTo(MIN_ACK_TIMEOUT) < 0 || t.compareTo(MAX_ACK_TIMEOUT) > 0) {
            problems.add("directAckTimeout: must be between 30 seconds and 1 hour");
        }
        if (s.fatigueThreshold() != null && s.fatigueThreshold().compareTo(MIN_FATIGUE) < 0) {
            problems.add("fatigueThreshold: must be at least 15 minutes or null");
        }
        if (!problems.isEmpty()) {
            throw new ValidationException("Request is invalid", problems);
        }
    }

    static Map<String, Object> json(PeopleSettings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("defaultDirectChannels", s.defaultDirectChannels().stream().map(Enum::name).toList());
        m.put("directAckTimeout", s.directAckTimeout().toString());
        m.put("fatigueThreshold", s.fatigueThreshold() == null ? null : s.fatigueThreshold().toString());
        return m;
    }
}
