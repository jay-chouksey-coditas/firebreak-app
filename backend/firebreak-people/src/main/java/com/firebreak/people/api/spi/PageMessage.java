package com.firebreak.people.api.spi;

import com.firebreak.common.IncidentId;

/** The outbound text of a page. title is null for restricted incidents: only id and severity leave (FR-DEC-07). */
public record PageMessage(IncidentId incidentId, Long incidentNumber, String severity, String title, String text) {
}
