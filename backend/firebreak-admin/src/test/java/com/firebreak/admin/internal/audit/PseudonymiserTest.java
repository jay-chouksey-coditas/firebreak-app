package com.firebreak.admin.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.firebreak.admin.internal.kms.LocalKms;
import com.firebreak.admin.support.DatabaseIT;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PseudonymiserTest extends DatabaseIT {

    private static final OrgId ORG = new OrgId(UUID.randomUUID());
    private static final UserId USER = new UserId(UUID.randomUUID());
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PersonalDataVault vault;
    private Pseudonymiser pseudonymiser;

    @BeforeEach
    void setUp() {
        vault = new PersonalDataVault(jdbc, LocalKms.ephemeral());
        pseudonymiser = new Pseudonymiser(vault, JSON);
    }

    private static final String PAYLOAD = "{\"name\":\"Alice Example\",\"email\":\"alice@example.com\","
            + "\"contactMethods\":[{\"type\":\"PHONE_SMS\",\"value\":\"+14155550123\",\"primary\":true}],\"orgRole\":\"ADMIN\"}";

    @Test
    void replacesNameEmailAndContactsWithTokensAndKeepsTheRest() {
        String stored = pseudonymiser.pseudonymise(ORG, USER, PAYLOAD);
        assertThat(stored).doesNotContain("Alice", "alice@example.com", "+14155550123");
        assertThat(JSON.readTree(stored).get("orgRole").asString()).isEqualTo("ADMIN");
        assertThat(JSON.readTree(stored).get("name").asString()).startsWith("pdv:");
    }

    @Test
    void restoresRealValuesFromTheVault() {
        String stored = pseudonymiser.pseudonymise(ORG, USER, PAYLOAD);
        assertThat(JSON.readTree(pseudonymiser.restore(ORG, stored))).isEqualTo(JSON.readTree(PAYLOAD));
    }

    @Test
    void nothingPersonalIsLeftInTheVaultTableInPlainText() {
        pseudonymiser.pseudonymise(ORG, USER, PAYLOAD);
        var rows = jdbc.sql("select value_encrypted from personal_data_vault").query(String.class).list();
        assertThat(rows).hasSize(3).noneMatch(r -> r.contains("Alice") || r.contains("alice@example.com") || r.contains("+1415"));
    }

    @Test
    void afterAnonymisationValuesAreGoneButEntriesStillRender() {
        String stored = pseudonymiser.pseudonymise(ORG, USER, PAYLOAD);
        assertThat(vault.deleteAllFor(ORG, USER)).isEqualTo(3);
        var restored = JSON.readTree(pseudonymiser.restore(ORG, stored));
        assertThat(restored.get("name").asString()).isEqualTo(Pseudonymiser.REMOVED);
        assertThat(restored.get("email").asString()).isEqualTo(Pseudonymiser.REMOVED);
        assertThat(restored.get("orgRole").asString()).isEqualTo("ADMIN");
    }

    @Test
    void vaultValuesAreScopedToTheirOrganisation() {
        String stored = pseudonymiser.pseudonymise(ORG, USER, PAYLOAD);
        String token = JSON.readTree(stored).get("name").asString();
        assertThat(vault.resolve(new OrgId(UUID.randomUUID()), token)).isEmpty();
    }

    @Test
    void nullAndMissingFieldsAreHandled() {
        assertThat(pseudonymiser.pseudonymise(ORG, USER, null)).isNull();
        assertThat(pseudonymiser.restore(ORG, null)).isNull();
        String stored = pseudonymiser.pseudonymise(ORG, USER, "{\"orgRole\":\"VIEWER\"}");
        assertThat(JSON.readTree(stored).get("orgRole").asString()).isEqualTo("VIEWER");
        assertThat(JSON.readTree(pseudonymiser.pseudonymise(ORG, USER, "{\"name\":null}")).get("name").isNull()).isTrue();
    }

    @Test
    void pseudonymisingTwiceDoesNotDoubleWrapTokens() {
        String once = pseudonymiser.pseudonymise(ORG, USER, PAYLOAD);
        assertThat(pseudonymiser.pseudonymise(ORG, USER, once)).isEqualTo(once);
    }

    @Test
    void aUserPayloadThatIsNotAnObjectIsRejectedRatherThanStoredWithPersonalData() {
        assertThatIllegalArgumentException().isThrownBy(() -> pseudonymiser.pseudonymise(ORG, USER, "[1,2]"));
        assertThatIllegalArgumentException().isThrownBy(() -> pseudonymiser.pseudonymise(ORG, USER, "not json"));
    }

    @Test
    void unicodeValuesRoundTrip() {
        String p = "{\"name\":\"名前 😀 \\\"quoted\\\"\"}";
        assertThat(JSON.readTree(pseudonymiser.restore(ORG, pseudonymiser.pseudonymise(ORG, USER, p))))
                .isEqualTo(JSON.readTree(p));
    }
}
