package com.firebreak.admin.internal.audit;

import com.firebreak.admin.internal.kms.KmsPort;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Keeps the real values behind audit pseudonym tokens, encrypted via {@link KmsPort}. Deleting a user's rows
 * (anonymisation, B4) removes the personal data while leaving every audit entry and hash untouched.
 */
@Component
public class PersonalDataVault {

    static final String TOKEN_PREFIX = "pdv:";

    private final JdbcClient jdbc;
    private final KmsPort kms;

    public PersonalDataVault(JdbcClient jdbc, KmsPort kms) {
        this.jdbc = jdbc;
        this.kms = kms;
    }

    /** Stores {@code value} for the user and returns the token to put in the audit payload instead. */
    public String store(OrgId org, UserId user, String value) {
        String token = TOKEN_PREFIX + UUID.randomUUID();
        jdbc.sql("insert into personal_data_vault (token, org_id, user_id, value_encrypted) values (?, ?, ?, ?)")
                .params(token, org.value(), user.value(), kms.encrypt(org, value))
                .update();
        return token;
    }

    /** Empty once the user has been anonymised. */
    public Optional<String> resolve(OrgId org, String token) {
        return jdbc.sql("select value_encrypted from personal_data_vault where token = ? and org_id = ?")
                .params(token, org.value())
                .query(String.class)
                .optional()
                .map(c -> kms.decrypt(org, c));
    }

    /** Anonymisation: forget everything stored for this user. */
    public int deleteAllFor(OrgId org, UserId user) {
        return jdbc.sql("delete from personal_data_vault where org_id = ? and user_id = ?")
                .params(org.value(), user.value())
                .update();
    }
}
