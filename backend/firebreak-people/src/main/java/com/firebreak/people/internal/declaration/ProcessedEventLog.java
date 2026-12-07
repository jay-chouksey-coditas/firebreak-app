package com.firebreak.people.internal.declaration;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.people.internal.Sql;
import java.time.Clock;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Remembers which incident events were fully handled (redelivery by the publication registry must change nothing) and whether
 * an incident already ended, so a Resolved that overtakes its Declared still stops the declaration paging.
 */
@Component
public class ProcessedEventLog {

    private final JdbcClient jdbc;
    private final Clock clock;

    public ProcessedEventLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public boolean seen(UUID eventId) {
        return jdbc.sql("select count(*) from people_processed_event where event_id = ?").params(eventId).query(Integer.class).single() > 0;
    }

    /** Written after the last step, so a crash in between lets the redelivery run every (idempotent) step again. */
    public void mark(UUID eventId) {
        try {
            jdbc.sql("insert into people_processed_event (event_id, processed_at) values (?,?)").params(eventId, Sql.at(clock.instant())).update();
        } catch (DuplicateKeyException e) {
            // a concurrent redelivery got there first
        }
    }

    public boolean ended(IncidentId incident) {
        return jdbc.sql("select ended from people_incident_state where incident_id = ?").params(incident.value()).query(Boolean.class).optional()
                .orElse(false);
    }

    public void setEnded(OrgId org, IncidentId incident, boolean ended) {
        int n = jdbc.sql("update people_incident_state set ended = ?, updated_at = ? where incident_id = ?")
                .params(ended, Sql.at(clock.instant()), incident.value()).update();
        if (n == 0) {
            try {
                jdbc.sql("insert into people_incident_state (incident_id, org_id, ended, updated_at) values (?,?,?,?)")
                        .params(incident.value(), org.value(), ended, Sql.at(clock.instant())).update();
            } catch (DuplicateKeyException e) {
                setEnded(org, incident, ended);
            }
        }
    }
}
