package com.firebreak.catalog.internal.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.ServiceSpec;
import com.firebreak.catalog.internal.imports.ImportParseException.Kind;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** TC-CAT-YAML-001/002/020..026/040..044, IMP-024/031/035/053, SPC-004. Evil documents are built inline. */
class ImportDocumentParserTest {

    private final ImportDocumentParser parser = new ImportDocumentParser();

    private static final String YAML = "application/yaml";
    private static final String JSON = "application/json";

    private static final String SMALL_YAML = """
            apiVersion: firebreak/v1
            kind: ServiceCatalog
            services:
              - key: checkout-api
                name: Checkout API
                owningTeam: payments
                tier: TIER_1
                dependsOn: [payments-gateway, user-db]
                onCall:
                  tool: PAGERDUTY
                  serviceId: PX1234
                  escalationPolicyId: PY5678
                runbooks:
                  - title: Checkout errors spike
                    url: https://wiki.example.com/runbooks/checkout
                alertMatch:
                  - label: service
                    value: checkout-api
              - key: user-db
                name: User DB
                owningTeam: platform
            """;

    private static final String SMALL_JSON = """
            {"apiVersion":"firebreak/v1","kind":"ServiceCatalog","services":[
              {"key":"checkout-api","name":"Checkout API","owningTeam":"payments","tier":"TIER_1",
               "dependsOn":["payments-gateway","user-db"],
               "onCall":{"tool":"PAGERDUTY","serviceId":"PX1234","escalationPolicyId":"PY5678"},
               "runbooks":[{"title":"Checkout errors spike","url":"https://wiki.example.com/runbooks/checkout"}],
               "alertMatch":[{"label":"service","value":"checkout-api"}]},
              {"key":"user-db","name":"User DB","owningTeam":"platform"}]}
            """;

    private List<ServiceSpec> yaml(String s) {
        return parser.parse(s.getBytes(StandardCharsets.UTF_8), YAML);
    }

    private void assertRejected(String doc, String type, Kind kind) {
        assertThatThrownBy(() -> parser.parse(doc.getBytes(StandardCharsets.UTF_8), type))
                .isInstanceOfSatisfying(ImportParseException.class, e -> assertThat(e.kind()).isEqualTo(kind));
    }

    private static String wrap(String services) {
        return "apiVersion: firebreak/v1\nkind: ServiceCatalog\nservices:\n" + services;
    }

    @Test
    void validYamlAndJsonParseToTheSameSpecs() {
        List<ServiceSpec> y = yaml(SMALL_YAML);
        List<ServiceSpec> j = parser.parse(SMALL_JSON.getBytes(StandardCharsets.UTF_8), JSON);
        assertThat(y).hasSize(2).isEqualTo(j);
        ServiceSpec s = y.get(0);
        assertThat(s.key()).isEqualTo("checkout-api");
        assertThat(s.dependsOn()).containsExactly("payments-gateway", "user-db");
        assertThat(s.onCall().escalationPolicyId()).isEqualTo("PY5678");
        assertThat(s.runbooks().get(0).url()).startsWith("https://");
        assertThat(s.alertMatch().get(0).label()).isEqualTo("service");
        assertThat(y.get(1).onCall()).isNull();
        assertThat(y.get(1).tier()).isNull();
    }

    @Test
    void anchorsWithinTheCapAreFine() {
        String doc = wrap("  - &t\n    key: a\n    name: A\n    owningTeam: x\n  - *t\n");
        assertThat(yaml(doc)).hasSize(2);
    }

    @Test
    void scalarsStayStrings() {
        List<ServiceSpec> s = yaml(wrap("  - key: no\n    name: on\n    owningTeam: 1e3\n    tier: 1\n"));
        assertThat(s.get(0).key()).isEqualTo("no");
        assertThat(s.get(0).name()).isEqualTo("on");
        assertThat(s.get(0).owningTeam()).isEqualTo("1e3");
        assertThat(s.get(0).tier()).isEqualTo("1");
    }

    @Test
    void customTagsAreRejectedBeforeAnythingIsInstantiated() {
        for (String tag : List.of("!!java.net.URL", "!!javax.script.ScriptEngineManager", "!!python/object:os.system", "!custom")) {
            assertRejected(wrap("  - key: a\n    name: " + tag + " [\"http://example.invalid\"]\n    owningTeam: x\n"), YAML, Kind.INVALID);
        }
    }

    @Test
    @Timeout(value = 2)
    void aliasBombIsRejectedQuickly() {
        StringBuilder sb = new StringBuilder("apiVersion: firebreak/v1\nkind: ServiceCatalog\nx: &a0 [a, a, a, a, a, a, a, a, a]\n");
        for (int i = 1; i < 12; i++) {
            sb.append("y").append(i).append(": &a").append(i).append(" [");
            for (int j = 0; j < 9; j++) {
                sb.append(j == 0 ? "" : ", ").append("*a").append(i - 1);
            }
            sb.append("]\n");
        }
        sb.append("services: []\n");
        assertRejected(sb.toString(), YAML, Kind.INVALID);
    }

    @Test
    @Timeout(value = 2)
    void deepNestingIsRejectedWithoutStackOverflow() {
        assertRejected(wrap("  - key: a\n    name: " + "[".repeat(10_000) + "\n"), YAML, Kind.INVALID);
        assertRejected("[".repeat(10_000), JSON, Kind.INVALID);
    }

    @Test
    void sizeLimitIsFiveMegabytes() {
        byte[] over = new byte[ImportDocumentParser.MAX_BYTES + 1];
        java.util.Arrays.fill(over, (byte) ' ');
        assertThatThrownBy(() -> parser.parse(over, YAML)).isInstanceOfSatisfying(ImportParseException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.TOO_LARGE));

        String head = "apiVersion: firebreak/v1\nkind: ServiceCatalog\nservices: []\n#";
        byte[] exact = new byte[ImportDocumentParser.MAX_BYTES];
        java.util.Arrays.fill(exact, (byte) 'x');
        byte[] h = head.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(h, 0, exact, 0, h.length);
        assertThat(parser.parse(exact, YAML)).isEmpty();
    }

    @Test
    void multiDocumentDuplicateKeysMalformedAndEmptyAreRejected() {
        assertRejected(SMALL_YAML + "---\n" + SMALL_YAML, YAML, Kind.INVALID);
        assertRejected(wrap("  - key: a\n    key: b\n    name: A\n    owningTeam: x\n"), YAML, Kind.INVALID);
        assertRejected("apiVersion: [unclosed\n", YAML, Kind.INVALID);
        assertRejected("", YAML, Kind.INVALID);
        assertRejected("{\"apiVersion\": ", JSON, Kind.INVALID);
        assertRejected("{\"apiVersion\":\"firebreak/v1\",\"kind\":\"ServiceCatalog\",\"services\":[]} extra", JSON, Kind.INVALID);
    }

    @Test
    void malformedYamlMessageHasPositionButNoClassNames() {
        assertThatThrownBy(() -> yaml("apiVersion: [unclosed\nkind: x\n")).isInstanceOfSatisfying(ImportParseException.class, e -> {
            assertThat(e.getMessage()).contains("line");
            assertThat(e.getMessage()).doesNotContain("org.yaml").doesNotContain("Exception");
        });
    }

    @Test
    void latinOneBytesAreRejectedAndBomIsAccepted() {
        byte[] latin = wrap("  - key: a\n    name: café\n    owningTeam: x\n").getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> parser.parse(latin, YAML)).isInstanceOfSatisfying(ImportParseException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.UNSUPPORTED_MEDIA_TYPE));
        byte[] body = ("﻿" + wrap("  - key: a\n    name: A\n    owningTeam: x\n")).getBytes(StandardCharsets.UTF_8);
        assertThat(parser.parse(body, YAML)).hasSize(1);
    }

    @Test
    void wrongTypesEnvelopeAndUnknownFieldsAreRejected() {
        assertRejected(wrap("  - key: a\n    name: A\n    owningTeam: x\n    dependsOn: nope\n"), YAML, Kind.INVALID);
        assertRejected(wrap("  - key: a\n    name: A\n    owningTeam: x\n    runbooks: {}\n"), YAML, Kind.INVALID);
        assertRejected(wrap("  - key: a\n    name: A\n    owningTeam: x\n    foo: bar\n"), YAML, Kind.INVALID);
        assertRejected(wrap("  - key: a\n    name: A\n    owningTeam: x\n    statusPageComponent: c\n"), YAML, Kind.INVALID);
        assertRejected("apiVersion: firebreak/v1\nkind: Other\nservices: []\n", YAML, Kind.INVALID);
        assertRejected("apiVersion: firebreak/v2\nkind: ServiceCatalog\nservices: []\n", YAML, Kind.INVALID);
        assertRejected("apiVersion: firebreak/v1\nkind: ServiceCatalog\n", YAML, Kind.INVALID);
        assertRejected("{\"apiVersion\":\"firebreak/v1\",\"kind\":\"ServiceCatalog\",\"services\":[{\"key\":\"a\",\"name\":\"A\","
                + "\"owningTeam\":\"x\",\"tier\":1}]}", JSON, Kind.INVALID);
    }

    @Test
    void mediaTypeIsChecked() {
        assertRejected(SMALL_YAML, "text/plain", Kind.UNSUPPORTED_MEDIA_TYPE);
        assertRejected(SMALL_YAML, null, Kind.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void serviceCountLimitIsOneThousand() {
        StringBuilder ok = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            ok.append("  - key: s").append(i).append("\n    name: S").append(i).append("\n    owningTeam: x\n");
        }
        assertThat(yaml(wrap(ok.toString()))).hasSize(1000);
        ok.append("  - key: extra\n    name: X\n    owningTeam: x\n");
        assertRejected(wrap(ok.toString()), YAML, Kind.TOO_LARGE);
    }

    @Test
    void emptyServicesListIsValid() {
        assertThat(yaml("apiVersion: firebreak/v1\nkind: ServiceCatalog\nservices: []\n")).isEmpty();
    }
}
