package com.firebreak.archfixtures.kernel.common;

import com.firebreak.archfixtures.kernel.incident.api.IncidentApi;

/** Violates: common depending on another module. */
public class UsesIncidentModule { IncidentApi api; }
