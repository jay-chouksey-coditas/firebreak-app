package com.firebreak.admin.internal.apikey;

import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.OrgId;
import java.time.Instant;

/** An API key as stored: never carries the secret, only the prefix shown in the UI. */
public record ApiKeyRecord(ApiKeyId id, OrgId orgId, String name, String prefix, OrgRole role, String createdBy,
        Instant createdAt, Instant lastUsedAt, Instant expiresAt, Instant revokedAt) {

    /** Valid at {@code now}: not revoked and not expired. A key is expired at exactly its expiry time (KEY-017). */
    public boolean validAt(Instant now) {
        return revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }
}
