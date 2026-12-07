package com.firebreak.incident.api;

import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import java.util.Set;

/** Alert ingest and the triage inbox (FR-DEC-02, decisions C1, C2, D4). */
public interface TriageService {

    /** Called by integrations; the caller is an integration actor. Ingest rules 1-3 of specs 3.5. */
    AlertView ingest(IngestAlert cmd);

    /** Any org user or API key (decision C2). */
    TriageItemView report(ReportProblem cmd);

    /** Admin/Responder. Open (DETECTED) items only, newest detection first. */
    Page<TriageItemView> listOpen(PageRequest page);

    /** Admin/Responder. @throws com.firebreak.common.NotFoundException unless the id is an open triage item of the caller organisation */
    TriageItemView get(IncidentId triageId);

    /** The severity is always required (decision C4); the services replace the item services when given (decision D4). */
    IncidentView promote(IncidentId triageId, SeverityId severity, String title, IncidentTypeId type, Visibility visibility,
            Set<ServiceId> affectedServiceIds);

    /** Moves every alert to the target; the target must be active and editable by the caller. */
    void merge(IncidentId triageId, IncidentId targetId);

    /** Reason FALSE_ALARM or NOT_AN_INCIDENT. */
    void dismiss(IncidentId triageId, DeclineReason reason, String note);
}
