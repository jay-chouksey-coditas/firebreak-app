package com.firebreak.catalog.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** TC-CAT-SVC-003/005/007/008/011/026/027/028/031/032/050, RUN-006, AMR-005/006/008/020..022/040/041. */
class ServiceRulesTest {

    private static final TeamId TEAM = new TeamId(UUID.randomUUID());

    private static ServiceDraft draft(String key, String name) {
        return new ServiceDraft(key, name, TEAM, null, null, List.of());
    }

    private static void assertInvalid(Runnable r, String field) {
        assertThatThrownBy(r::run).isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(((ValidationException) e).details()).anyMatch(d -> d.startsWith(field + ":")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "0", "a-b-c", "x012345678901234567890123456789012345678901234567890123456789ab"})
    void validKeys(String key) {
        assertThatCode(() -> ServiceRules.validateDraft(draft(key, "n"), true)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Checkout", "-abc", "abc_def", "a b", "", "x0123456789012345678901234567890123456789012345678901234567890123", "café", "abc/def"})
    void invalidKeys(String key) {
        assertInvalid(() -> ServiceRules.validateDraft(draft(key, "n"), true), "key");
    }

    @Test
    void keyIsIgnoredOnUpdate() {
        assertThatCode(() -> ServiceRules.validateDraft(draft("NOT A KEY", "n"), false)).doesNotThrowAnyException();
    }

    @Test
    void nameLengthAndBlank() {
        assertThatCode(() -> ServiceRules.validateDraft(draft("a", "x"), true)).doesNotThrowAnyException();
        assertThatCode(() -> ServiceRules.validateDraft(draft("a", "x".repeat(100)), true)).doesNotThrowAnyException();
        assertInvalid(() -> ServiceRules.validateDraft(draft("a", ""), true), "name");
        assertInvalid(() -> ServiceRules.validateDraft(draft("a", "   "), true), "name");
        assertInvalid(() -> ServiceRules.validateDraft(draft("a", "x".repeat(101)), true), "name");
        assertInvalid(() -> ServiceRules.validateDraft(draft("a", null), true), "name");
    }

    @Test
    void owningTeamRequired() {
        assertInvalid(() -> ServiceRules.validateDraft(new ServiceDraft("a", "n", null, null, null, List.of()), true),
                "owningTeamId");
    }

    @Test
    void nameFoldIgnoresCaseAndOuterWhitespace() {
        assertThat(ServiceRules.nameFold("  Checkout API ")).isEqualTo(ServiceRules.nameFold("checkout api"));
        assertThat(ServiceRules.normalizeName("  X ")).isEqualTo("X");
    }

    @ParameterizedTest
    @ValueSource(strings = {"TIER_0", "TIER_5", "tier_1", "1", ""})
    void invalidTiers(String tier) {
        assertThatThrownBy(() -> Tier.parse(tier)).isInstanceOf(ValidationException.class);
    }

    @Test
    void validTiersAndNull() {
        assertThat(Tier.parse("TIER_1")).isEqualTo(Tier.TIER_1);
        assertThat(Tier.parse("TIER_4")).isEqualTo(Tier.TIER_4);
        assertThat(Tier.parse(null)).isNull();
    }

    @Test
    void onCallReferenceRules() {
        assertThatCode(() -> ServiceRules.validateOnCall(new OnCallReference(OnCallTool.OPSGENIE, "x", null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> ServiceRules.validateOnCall(new OnCallReference(OnCallTool.OPSGENIE, "x".repeat(200), "p")))
                .doesNotThrowAnyException();
        assertInvalid(() -> ServiceRules.validateOnCall(new OnCallReference(OnCallTool.OPSGENIE, "", null)),
                "onCallRef.externalServiceId");
        assertInvalid(() -> ServiceRules.validateOnCall(new OnCallReference(OnCallTool.OPSGENIE, "x".repeat(201), null)),
                "onCallRef.externalServiceId");
        assertInvalid(() -> ServiceRules.validateOnCall(new OnCallReference(OnCallTool.OPSGENIE, null, null)),
                "onCallRef.externalServiceId");
        assertInvalid(() -> ServiceRules.validateOnCall(new OnCallReference(null, "x", null)), "onCallRef.tool");
    }

    @Test
    void alertRulesCaseSensitiveAndNotTrimmed() {
        assertThatCode(() -> ServiceRules.validateRules(List.of(new AlertMatchRule("service", "checkout"),
                new AlertMatchRule("Service", "checkout"), new AlertMatchRule("service", "Checkout"),
                new AlertMatchRule("service", "checkout ")))).doesNotThrowAnyException();
    }

    @Test
    void alertRuleDuplicateAndLimits() {
        assertInvalid(() -> ServiceRules.validateRules(List.of(new AlertMatchRule("service", "x"),
                new AlertMatchRule("service", "x"))), "alertMatchRules[1]");
        List<AlertMatchRule> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twenty.add(new AlertMatchRule("k" + i, "v"));
        }
        assertThatCode(() -> ServiceRules.validateRules(twenty)).doesNotThrowAnyException();
        twenty.add(new AlertMatchRule("k20", "v"));
        assertInvalid(() -> ServiceRules.validateRules(twenty), "alertMatchRules");
        assertInvalid(() -> ServiceRules.validateRules(List.of(new AlertMatchRule("", "v"))), "alertMatchRules[0].labelKey");
        assertInvalid(() -> ServiceRules.validateRules(List.of(new AlertMatchRule("k", ""))), "alertMatchRules[0].labelValue");
        assertInvalid(() -> ServiceRules.validateRules(List.of(new AlertMatchRule("k".repeat(101), "v"))),
                "alertMatchRules[0].labelKey");
        assertInvalid(() -> ServiceRules.validateRules(List.of(new AlertMatchRule("k", "v".repeat(201)))),
                "alertMatchRules[0].labelValue");
    }

    private static RunbookLinkDraft link(String title, String url) {
        return new RunbookLinkDraft(null, title, url, List.of());
    }

    @Test
    void runbookLimitsTitleUrlAndSteps() {
        List<RunbookLinkDraft> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twenty.add(link("t" + i, "https://wiki/" + i));
        }
        assertThatCode(() -> ServiceRules.validateRunbooks(twenty)).doesNotThrowAnyException();
        twenty.add(link("t", "https://wiki/x"));
        assertInvalid(() -> ServiceRules.validateRunbooks(twenty), "runbooks");
        assertInvalid(() -> ServiceRules.validateRunbooks(List.of(link("", "https://wiki/x"))), "runbooks[0].title");
        assertInvalid(() -> ServiceRules.validateRunbooks(List.of(link("t".repeat(201), "https://wiki/x"))),
                "runbooks[0].title");
        assertInvalid(() -> ServiceRules.validateRunbooks(List.of(link("t", "javascript:alert(1)"))), "runbooks[0].url");
        assertInvalid(() -> ServiceRules.validateRunbooks(List.of(
                new RunbookLinkDraft(null, "t", "https://wiki/x", List.of("step")))), "runbooks[0].steps");
    }
}
