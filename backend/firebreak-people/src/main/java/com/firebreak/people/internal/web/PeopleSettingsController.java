package com.firebreak.people.internal.web;

import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.api.PeopleSettingsService;
import com.firebreak.people.internal.Caller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Paging and fatigue settings: any responder reads, an Admin changes (specs 7). */
@RestController
@RequestMapping("/api/v1/people/settings")
class PeopleSettingsController {

    private final PeopleSettingsService settings;
    private final Caller caller;

    PeopleSettingsController(PeopleSettingsService settings, Caller caller) {
        this.settings = settings;
        this.caller = caller;
    }

    @GetMapping
    PeopleSettings get() {
        return settings.get(caller.org());
    }

    @PutMapping
    PeopleSettings update(@RequestBody PeopleSettings body) {
        return settings.update(caller.org(), body);
    }
}
