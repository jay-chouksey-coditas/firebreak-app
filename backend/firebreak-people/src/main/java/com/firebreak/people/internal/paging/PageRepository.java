package com.firebreak.people.internal.paging;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageDelivery;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageReason;
import com.firebreak.people.api.PageRecipient;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.TargetType;
import com.firebreak.people.internal.Sql;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of pages, recipients, deliveries and early provider acks. State changes are compare-and-set on the current state. */
@Repository
public class PageRepository {

    private static final String COLS = "id, org_id, incident_id, target_type, target_id, route, reason, incident_number, title, severity, restricted, "
            + "message, triggered_by, triggered_at, dispatched_at, tool, provider_ref, state, fallback, acked_by, acked_at, ack_source, ended_at, "
            + "end_reason, channel_order, ack_timeout_seconds, next_escalation_at, declaration_key";

    private final JdbcClient jdbc;
    private final AtomicLong deliverySeq = new AtomicLong(System.nanoTime());

    public PageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static PageRow map(java.sql.ResultSet rs) throws java.sql.SQLException {
        String route = rs.getString("route");
        String tool = rs.getString("tool");
        String source = rs.getString("ack_source");
        long number = rs.getLong("incident_number");
        Long incidentNumber = rs.wasNull() ? null : number;
        return new PageRow(new PageId(Sql.uuid(rs, "id")), new OrgId(Sql.uuid(rs, "org_id")), new IncidentId(Sql.uuid(rs, "incident_id")),
                TargetType.valueOf(rs.getString("target_type")), Sql.uuid(rs, "target_id"), route == null ? null : PageRoute.valueOf(route),
                PageReason.valueOf(rs.getString("reason")), incidentNumber, rs.getString("title"), rs.getString("severity"),
                rs.getBoolean("restricted"), rs.getString("message"), Sql.decode(rs.getString("triggered_by")), Sql.instant(rs, "triggered_at"),
                Sql.instant(rs, "dispatched_at"), tool == null ? null : OnCallTool.valueOf(tool), rs.getString("provider_ref"),
                PageState.valueOf(rs.getString("state")), rs.getBoolean("fallback"), Sql.user(rs, "acked_by"), Sql.instant(rs, "acked_at"),
                source == null ? null : AckSource.valueOf(source), Sql.instant(rs, "ended_at"), rs.getString("end_reason"),
                Arrays.stream(rs.getString("channel_order").split(",")).filter(s -> !s.isBlank()).map(PageChannel::valueOf).toList(),
                Duration.ofSeconds(rs.getLong("ack_timeout_seconds")), Sql.instant(rs, "next_escalation_at"), rs.getString("declaration_key"));
    }

    public void insert(PageRow p) {
        jdbc.sql("insert into people_page (" + COLS + ") values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(p.id().value(), p.org().value(), p.incident().value(), p.targetType().name(), p.targetId(), p.route() == null ? null : p.route().name(),
                        p.reason().name(), p.incidentNumber(), p.title(), p.severity(), p.restricted(), p.message(), Sql.encode(p.triggeredBy()),
                        Sql.at(p.triggeredAt()), Sql.at(p.dispatchedAt()), p.tool() == null ? null : p.tool().name(), p.providerRef(), p.state().name(),
                        p.fallback(), Sql.raw(p.ackedBy()), Sql.at(p.ackedAt()), p.ackSource() == null ? null : p.ackSource().name(), Sql.at(p.endedAt()),
                        p.endReason(), channels(p.channelOrder()), p.ackTimeout().toSeconds(), Sql.at(p.nextEscalationAt()), p.declarationKey())
                .update();
    }

    public static String channels(List<PageChannel> list) {
        return String.join(",", list.stream().map(Enum::name).toList());
    }

    public Optional<PageRow> find(PageId id) {
        return jdbc.sql("select " + COLS + " from people_page where id = ?").params(id.value()).query((rs, n) -> map(rs)).optional();
    }

    public Optional<PageRow> findByDeclarationKey(String key) {
        return jdbc.sql("select " + COLS + " from people_page where declaration_key = ?").params(key).query((rs, n) -> map(rs)).optional();
    }

    public List<PageRow> byIncident(IncidentId incident) {
        return jdbc.sql("select " + COLS + " from people_page where incident_id = ? order by triggered_at, id").params(incident.value())
                .query((rs, n) -> map(rs)).list();
    }

    public List<PageRow> openByIncident(IncidentId incident) {
        return jdbc.sql("select " + COLS + " from people_page where incident_id = ? and state in ('TRIGGERED','DISPATCHED') order by triggered_at")
                .params(incident.value()).query((rs, n) -> map(rs)).list();
    }

    public List<PageRow> byProviderRef(OrgId org, OnCallTool tool, String providerRef) {
        return jdbc.sql("select " + COLS + " from people_page where org_id = ? and tool = ? and provider_ref = ?")
                .params(org.value(), tool.name(), providerRef).query((rs, n) -> map(rs)).list();
    }

    /** Direct pages whose acknowledgement wait has run out. */
    public List<PageRow> due(Instant now) {
        return jdbc.sql("select " + COLS + " from people_page where state = 'DISPATCHED' and next_escalation_at is not null and next_escalation_at <= ? "
                + "order by next_escalation_at").params(Sql.at(now)).query((rs, n) -> map(rs)).list();
    }

    /** Moves a TRIGGERED page to DISPATCHED or FAILED; false when it was cancelled in the meantime. */
    public boolean finishDispatch(PageId id, PageState to, PageRoute route, OnCallTool tool, String providerRef, boolean fallback, Instant dispatchedAt,
            Instant nextEscalationAt, Instant endedAt, String endReason, List<PageChannel> channelOrder) {
        return jdbc.sql("update people_page set state = ?, route = ?, tool = ?, provider_ref = ?, fallback = ?, dispatched_at = ?, next_escalation_at = ?, "
                + "ended_at = ?, end_reason = ?, channel_order = ? where id = ? and state = 'TRIGGERED'")
                .params(to.name(), route.name(), tool == null ? null : tool.name(), providerRef, fallback, Sql.at(dispatchedAt), Sql.at(nextEscalationAt),
                        Sql.at(endedAt), endReason, channels(channelOrder), id.value()).update() == 1;
    }

    public boolean setNextEscalation(PageId id, Instant next) {
        return jdbc.sql("update people_page set next_escalation_at = ? where id = ? and state = 'DISPATCHED'").params(Sql.at(next), id.value()).update() == 1;
    }

    /** Ends an open page (TRIGGERED or DISPATCHED) in the given terminal state. */
    public boolean end(PageId id, PageState to, Instant at, String reason) {
        return jdbc.sql("update people_page set state = ?, ended_at = ?, end_reason = ?, next_escalation_at = null "
                + "where id = ? and state in ('TRIGGERED','DISPATCHED')").params(to.name(), Sql.at(at), reason, id.value()).update() == 1;
    }

    /** Dispatched direct pages where every channel was tried and nobody answered. */
    public boolean markUnacknowledged(PageId id, Instant at) {
        return jdbc.sql("update people_page set state = 'UNACKNOWLEDGED', ended_at = ?, next_escalation_at = null where id = ? and state = 'DISPATCHED'")
                .params(Sql.at(at), id.value()).update() == 1;
    }

    /** First acknowledgement wins: TRIGGERED, DISPATCHED and UNACKNOWLEDGED pages can still be acknowledged. */
    public boolean acknowledge(PageId id, UserId by, Instant at, AckSource source) {
        return jdbc.sql("update people_page set state = 'ACKNOWLEDGED', acked_by = ?, acked_at = ?, ack_source = ?, ended_at = ?, next_escalation_at = null "
                + "where id = ? and state in ('TRIGGERED','DISPATCHED','UNACKNOWLEDGED')").params(Sql.raw(by), Sql.at(at), source.name(), Sql.at(at), id.value())
                .update() == 1;
    }

    public void addRecipients(PageId id, List<PageRecipient> recipients) {
        int seq = jdbc.sql("select coalesce(max(seq), -1) + 1 from people_page_recipient where page_id = ?").params(id.value()).query(Integer.class).single();
        for (PageRecipient r : recipients) {
            jdbc.sql("insert into people_page_recipient (page_id, seq, user_id, display_name, external_ref) values (?,?,?,?,?)")
                    .params(id.value(), seq++, Sql.raw(r.userId()), r.displayName() == null ? "" : r.displayName(), r.externalRef()).update();
        }
    }

    public List<PageRecipient> recipients(PageId id) {
        return jdbc.sql("select user_id, display_name, external_ref from people_page_recipient where page_id = ? order by seq").params(id.value())
                .query((rs, n) -> new PageRecipient(Sql.user(rs, "user_id"), rs.getString("display_name"), rs.getString("external_ref"))).list();
    }

    public void addDelivery(PageId id, PageChannel channel, String recipient, Instant at, DeliveryStatus result, String error) {
        jdbc.sql("insert into people_page_delivery (id, page_id, seq, channel, recipient, attempted_at, result, error) values (?,?,?,?,?,?,?,?)")
                .params(UUID.randomUUID(), id.value(), deliverySeq.incrementAndGet(), channel.name(), recipient == null ? "" : recipient, Sql.at(at),
                        result.name(), error).update();
    }

    public List<PageDelivery> deliveries(PageId id) {
        return jdbc.sql("select channel, recipient, attempted_at, result, error from people_page_delivery where page_id = ? order by seq")
                .params(id.value()).query((rs, n) -> new PageDelivery(PageChannel.valueOf(rs.getString("channel")), rs.getString("recipient"),
                        Sql.instant(rs, "attempted_at"), DeliveryStatus.valueOf(rs.getString("result")), rs.getString("error"))).list();
    }

    /** Updates every delivery of the channel on the page (a provider callback names the channel, not the recipient). */
    public int updateDeliveryStatus(PageId id, PageChannel channel, DeliveryStatus status, String error) {
        return jdbc.sql("update people_page_delivery set result = ?, error = ? where page_id = ? and channel = ?")
                .params(status.name(), error, id.value(), channel.name()).update();
    }

    public record PendingAck(UUID id, String whoName, String whoEmail, String whoExternal, Instant at) {
    }

    public void addPendingAck(OrgId org, OnCallTool tool, String providerRef, String name, String email, String external, Instant at, Instant now) {
        jdbc.sql("insert into people_pending_ack (id, org_id, tool, provider_ref, who_name, who_email, who_external, ack_at, created_at) values (?,?,?,?,?,?,?,?,?)")
                .params(UUID.randomUUID(), org.value(), tool.name(), providerRef, name, email, external, Sql.at(at), Sql.at(now)).update();
    }

    public List<PendingAck> pendingAcks(OrgId org, OnCallTool tool, String providerRef) {
        return jdbc.sql("select id, who_name, who_email, who_external, ack_at from people_pending_ack where org_id = ? and tool = ? and provider_ref = ? order by ack_at")
                .params(org.value(), tool.name(), providerRef).query((rs, n) -> new PendingAck(Sql.uuid(rs, "id"), rs.getString("who_name"),
                        rs.getString("who_email"), rs.getString("who_external"), Sql.instant(rs, "ack_at"))).list();
    }

    public void deletePendingAck(UUID id) {
        jdbc.sql("delete from people_pending_ack where id = ?").params(id).update();
    }

    public int deletePendingAcksBefore(Instant cutoff) {
        return jdbc.sql("delete from people_pending_ack where created_at < ?").params(Sql.at(cutoff)).update();
    }

    /** Everyone a page of the incident went to, for ending their paged (seatless) participation when it ends. */
    public List<UserId> pagedUsers(IncidentId incident) {
        return jdbc.sql("select distinct r.user_id from people_page_recipient r join people_page p on p.id = r.page_id "
                + "where p.incident_id = ? and r.user_id is not null").params(incident.value())
                .query((rs, n) -> new UserId(Sql.uuid(rs, "user_id"))).list();
    }

    /** Pages stuck in TRIGGERED (the executor was lost, for example by a restart) that the sweeper dispatches again. */
    public List<PageRow> staleTriggered(Instant before) {
        return jdbc.sql("select " + COLS + " from people_page where state = 'TRIGGERED' and triggered_at <= ? order by triggered_at")
                .params(Sql.at(before)).query((rs, n) -> map(rs)).list();
    }
}
