package com.firebreak.incident.api;

/** Declaring incidents (FR-DEC-01). Actor and organisation come from the request context. */
public interface IncidentDeclarationService {

    /**
     * @throws com.firebreak.common.ForbiddenException unless the caller may declare incidents
     * @throws com.firebreak.common.ValidationException for a bad title, severity, type, service or time
     */
    IncidentView declare(DeclareIncident cmd);
}
