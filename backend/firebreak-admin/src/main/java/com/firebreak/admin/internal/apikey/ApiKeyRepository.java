package com.firebreak.admin.internal.apikey;

import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.OrgId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ApiKeyRepository {

    /** The record plus the stored hash, for verification only. */
    public record Stored(ApiKeyRecord key, String secretHash) {}

    private static final String COLS = "id, org_id, name, prefix, secret_hash, role, created_by, created_at, last_used_at, expires_at, revoked_at";

    private final JdbcClient jdbc;

    ApiKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime at(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    void insert(ApiKeyRecord k, String secretHash) {
        jdbc.sql("insert into api_key (" + COLS + ") values (?,?,?,?,?,?,?,?,?,?,?)")
                .params(k.id().value(), k.orgId().value(), k.name(), k.prefix(), secretHash, k.role().name(), k.createdBy(),
                        at(k.createdAt()), at(k.lastUsedAt()), at(k.expiresAt()), at(k.revokedAt()))
                .update();
    }

    Optional<ApiKeyRecord> find(OrgId org, ApiKeyId id) {
        return jdbc.sql("select " + COLS + " from api_key where org_id = ? and id = ?")
                .params(org.value(), id.value()).query((rs, n) -> map(rs).key()).optional();
    }

    /** By id across organisations: used to resolve an {@code api-key:<id>} actor. */
    public Optional<ApiKeyRecord> findAny(ApiKeyId id) {
        return jdbc.sql("select " + COLS + " from api_key where id = ?")
                .params(id.value()).query((rs, n) -> map(rs).key()).optional();
    }

    Optional<Stored> findByPrefix(String prefix) {
        return jdbc.sql("select " + COLS + " from api_key where prefix = ?")
                .params(prefix).query((rs, n) -> map(rs)).optional();
    }

    boolean prefixExists(String prefix) {
        return jdbc.sql("select count(*) from api_key where prefix = ?").params(prefix).query(Long.class).single() > 0;
    }

    List<ApiKeyRecord> list(OrgId org) {
        return jdbc.sql("select " + COLS + " from api_key where org_id = ? order by created_at, id")
                .params(org.value()).query((rs, n) -> map(rs).key()).list();
    }

    /** @return whether this call revoked it (false if it was already revoked) */
    boolean revoke(ApiKeyId id, Instant now) {
        return jdbc.sql("update api_key set revoked_at = ? where id = ? and revoked_at is null")
                .params(at(now), id.value()).update() == 1;
    }

    void touch(ApiKeyId id, Instant now) {
        jdbc.sql("update api_key set last_used_at = ? where id = ?").params(at(now), id.value()).update();
    }

    private static Stored map(ResultSet rs) throws SQLException {
        OffsetDateTime used = rs.getObject("last_used_at", OffsetDateTime.class);
        OffsetDateTime expires = rs.getObject("expires_at", OffsetDateTime.class);
        OffsetDateTime revoked = rs.getObject("revoked_at", OffsetDateTime.class);
        ApiKeyRecord k = new ApiKeyRecord(new ApiKeyId(rs.getObject("id", UUID.class)),
                new OrgId(rs.getObject("org_id", UUID.class)), rs.getString("name"), rs.getString("prefix"),
                OrgRole.valueOf(rs.getString("role")), rs.getString("created_by"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), used == null ? null : used.toInstant(),
                expires == null ? null : expires.toInstant(), revoked == null ? null : revoked.toInstant());
        return new Stored(k, rs.getString("secret_hash"));
    }
}
