package com.firebreak.people.api;

import com.firebreak.common.OrgId;

/** Reads need a Responder, writes an Admin. */
public interface PeopleSettingsService {

    PeopleSettings get(OrgId org);

    PeopleSettings update(OrgId org, PeopleSettings settings);
}
