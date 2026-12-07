package com.firebreak.timeline.internal.persistence;

import com.firebreak.common.OrgId;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Remembers a redaction whose evidence entry does not exist yet (the redaction overtook the attach, RED-021), so the entry is
 * created already redacted. Holds only the evidence id and the reason, never evidence content.
 */
@Component
public class RedactionTombstones {

    private final JdbcClient jdbc;

    public RedactionTombstones(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void remember(OrgId org, String evidenceId, String reason, Instant at) {
        jdbc.sql("insert into timeline_redaction_tombstone (org_id, evidence_id, reason, redacted_at) values (:org, :evidence, :reason, :at) "
                + "on conflict (org_id, evidence_id) do nothing")
                .param("org", org.value()).param("evidence", evidenceId).param("reason", reason).param("at", Sql.at(at)).update();
    }

    public boolean exists(OrgId org, String evidenceId) {
        return jdbc.sql("select count(*) from timeline_redaction_tombstone where org_id = :org and evidence_id = :evidence")
                .param("org", org.value()).param("evidence", evidenceId).query(Long.class).single() > 0;
    }
}
