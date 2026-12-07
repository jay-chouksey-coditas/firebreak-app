package com.firebreak.admin.internal.org;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.common.OrgId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OrgRepository {

    private static final String COLUMNS = "id, name, timezone, plan, purchased_seats, incident_retention_days, "
            + "audit_retention_days, created_at";

    private final JdbcClient jdbc;

    public OrgRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Organisation o) {
        jdbc.sql("insert into organisation (" + COLUMNS + ") values (?,?,?,?,?,?,?,?)")
                .params(o.id().value(), o.name(), o.timeZone().getId(), o.plan().name(), o.purchasedSeats(),
                        o.retention().incidentDataRetentionDays(), o.retention().auditRetentionDays(),
                        OffsetDateTime.ofInstant(o.createdAt(), ZoneOffset.UTC))
                .update();
    }

    Optional<Organisation> find(OrgId id) {
        return jdbc.sql("select " + COLUMNS + " from organisation where id = ?")
                .params(id.value()).query(OrgRepository::map).optional();
    }

    /** Locks the organisation row until the transaction ends (settings and retention changes are one at a time). */
    public Optional<Organisation> findForUpdate(OrgId id) {
        return jdbc.sql("select " + COLUMNS + " from organisation where id = ? for update")
                .params(id.value()).query(OrgRepository::map).optional();
    }

    void updateSettings(OrgId id, String name, ZoneId timeZone) {
        jdbc.sql("update organisation set name = ?, timezone = ? where id = ?")
                .params(name, timeZone.getId(), id.value()).update();
    }

    void updateRetention(OrgId id, RetentionPolicy p) {
        jdbc.sql("update organisation set incident_retention_days = ?, audit_retention_days = ? where id = ?")
                .params(p.incidentDataRetentionDays(), p.auditRetentionDays(), id.value()).update();
    }

    /** The last applied provider update's time, or empty if billing has never synced this organisation. */
    public Optional<java.time.Instant> lastAppliedEffectiveAt(OrgId id) {
        return jdbc.sql("select last_applied_effective_at from organisation where id = ?").params(id.value())
                .query((rs, n) -> Optional.ofNullable(rs.getObject(1, OffsetDateTime.class)).map(OffsetDateTime::toInstant))
                .single();
    }

    /** The only statement that writes plan and purchased seats; called by SubscriptionSyncImpl alone (A1). */
    public void updateSubscription(OrgId id, Plan plan, Integer purchasedSeats, String subscriptionRef,
            java.time.Instant effectiveAt) {
        jdbc.sql("update organisation set plan = ?, purchased_seats = ?, subscription_ref = ?, "
                + "last_applied_effective_at = ? where id = ?")
                .params(plan.name(), purchasedSeats, subscriptionRef, OffsetDateTime.ofInstant(effectiveAt, ZoneOffset.UTC),
                        id.value())
                .update();
    }

    /** Organisations that have a plan stored: the purge job walks these. */
    java.util.List<OrgId> allIds() {
        return jdbc.sql("select id from organisation order by id").query(UUID.class).list()
                .stream().map(OrgId::new).toList();
    }

    private static Organisation map(ResultSet rs, int n) throws SQLException {
        int audit = rs.getInt("audit_retention_days");
        int incident = rs.getInt("incident_retention_days");
        Integer incidentDays = rs.wasNull() ? null : incident;
        int seats = rs.getInt("purchased_seats");
        Integer purchased = rs.wasNull() ? null : seats;
        return new Organisation(new OrgId(rs.getObject("id", UUID.class)), rs.getString("name"),
                ZoneId.of(rs.getString("timezone")), Plan.valueOf(rs.getString("plan")), purchased,
                new RetentionPolicy(incidentDays, audit),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
