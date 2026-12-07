package com.firebreak.people.internal.settings;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.internal.Sql;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of the per-organisation people settings. */
@Repository
public class PeopleSettingsRepository {

    private final JdbcClient jdbc;

    public PeopleSettingsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<PeopleSettings> find(OrgId org) {
        return jdbc.sql("select default_channels, ack_timeout_seconds, fatigue_seconds from people_settings where org_id = ?")
                .params(org.value()).query((rs, n) -> new PeopleSettings(
                        Arrays.stream(rs.getString("default_channels").split(",")).map(PageChannel::valueOf).toList(),
                        Duration.ofSeconds(rs.getLong("ack_timeout_seconds")),
                        rs.getObject("fatigue_seconds") == null ? null : Duration.ofSeconds(rs.getLong("fatigue_seconds")))).optional();
    }

    public void save(OrgId org, PeopleSettings s, Instant now) {
        String channels = String.join(",", s.defaultDirectChannels().stream().map(Enum::name).toList());
        Long fatigue = s.fatigueThreshold() == null ? null : s.fatigueThreshold().toSeconds();
        int updated = jdbc.sql("update people_settings set default_channels = ?, ack_timeout_seconds = ?, fatigue_seconds = ?, updated_at = ? where org_id = ?")
                .params(channels, s.directAckTimeout().toSeconds(), fatigue, Sql.at(now), org.value()).update();
        if (updated == 0) {
            jdbc.sql("insert into people_settings (org_id, default_channels, ack_timeout_seconds, fatigue_seconds, updated_at) values (?,?,?,?,?)")
                    .params(org.value(), channels, s.directAckTimeout().toSeconds(), fatigue, Sql.at(now)).update();
        }
    }
}
