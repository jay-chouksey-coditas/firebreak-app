package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import java.net.URI;

/** The Slack channel and video bridge of an incident, reported by integrations (FR-DEC-04). One link per kind. */
public interface IncidentLinkService {

    /** Replaces the link of that kind. @throws com.firebreak.common.ValidationException unless the URL is http or https */
    void setLink(IncidentId incident, LinkKind kind, URI url, String label);

    /** No-op when there is no link of that kind. */
    void removeLink(IncidentId incident, LinkKind kind);
}
