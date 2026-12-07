package com.firebreak.catalog.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.catalog.api.ServiceQuery;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** TC-CAT-IMP-032..034/036, YAML-022, ORG-020/022, SPC-003. */
class CatalogImportControllerTest {

    private static final String YAML = """
            apiVersion: firebreak/v1
            kind: ServiceCatalog
            services:
              - key: a
                name: Alpha
                owningTeam: payments
                dependsOn: [b]
              - key: b
                name: Beta
                owningTeam: platform
            """;

    private final WebHarness h = new WebHarness();

    private ResultActions send(String path, String type, byte[] body) throws Exception {
        var b = post("/api/v1/service-catalog/import" + path).content(body);
        if (type != null) {
            b = b.contentType(type);
        }
        return h.mvc.perform(b);
    }

    private ResultActions yaml(String path, String doc) throws Exception {
        return send(path, "application/yaml", doc.getBytes(StandardCharsets.UTF_8));
    }

    private long total() {
        return h.f.catalog.search(h.f.orgA, ServiceQuery.firstPage()).total();
    }

    @Test
    void yamlImportCreatesAndReports() throws Exception {
        yaml("", YAML).andExpect(status().isOk()).andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.counts.created").value(2)).andExpect(jsonPath("$.changes[0].kind").value("CREATE"))
                .andExpect(jsonPath("$.errors.length()").value(0));
        assertThat(total()).isEqualTo(2);
        yaml("", YAML).andExpect(jsonPath("$.counts.unchanged").value(2));
    }

    @Test
    void jsonImportIsTheSameShape() throws Exception {
        String json = "{\"apiVersion\":\"firebreak/v1\",\"kind\":\"ServiceCatalog\",\"services\":[{\"key\":\"a\",\"name\":\"A\",\"owningTeam\":\"payments\"}]}";
        send("", "application/json", json.getBytes(StandardCharsets.UTF_8)).andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.created").value(1));
    }

    @Test
    void dryRunWritesNothingAndPruneArchives() throws Exception {
        yaml("?dryRun=true", YAML).andExpect(status().isOk()).andExpect(jsonPath("$.dryRun").value(true));
        assertThat(total()).isZero();
        yaml("", YAML);
        h.f.create("extra");
        yaml("?prune=true", YAML).andExpect(jsonPath("$.counts.archived").value(1));
        assertThat(total()).isEqualTo(2);
    }

    @Test
    void errorsAre422WithTheFullResultAndNothingApplied() throws Exception {
        String bad = YAML.replace("owningTeam: platform", "owningTeam: nowhere");
        yaml("", bad).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CATALOG_IMPORT_INVALID"))
                .andExpect(jsonPath("$.result.errors[0].index").value(1)).andExpect(jsonPath("$.result.errors[0].field").value("owningTeam"));
        assertThat(total()).isZero();
        yaml("?dryRun=true", bad).andExpect(status().isOk()).andExpect(jsonPath("$.errors.length()").value(1));
    }

    @Test
    void unreadableDocumentsMapToTheirStatus() throws Exception {
        yaml("", "apiVersion: [unclosed").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CATALOG_IMPORT_UNREADABLE"));
        yaml("", "apiVersion: firebreak/v1\nkind: ServiceCatalog\nservices:\n  - key: a\n    name: !!java.net.URL [\"http://x\"]\n")
                .andExpect(status().isUnprocessableEntity());
        send("", "text/plain", YAML.getBytes(StandardCharsets.UTF_8)).andExpect(status().isUnsupportedMediaType());
        send("", null, YAML.getBytes(StandardCharsets.UTF_8)).andExpect(status().isUnsupportedMediaType());
        send("", "application/yaml", new byte[0]).andExpect(status().isUnprocessableEntity());
        send("", "application/yaml", new byte[5 * 1024 * 1024 + 1]).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void onlyAdminsMayImportAndAnonymousIs401() throws Exception {
        h.as(h.f.orgA, h.f.viewer);
        yaml("", YAML).andExpect(status().isForbidden());
        yaml("?dryRun=true", YAML).andExpect(status().isForbidden());
        h.as(h.f.orgA, h.f.responder);
        yaml("", YAML).andExpect(status().isForbidden());
        h.ctx.actor = null;
        yaml("", YAML).andExpect(status().isUnauthorized());
        assertThat(total()).isZero();
    }

    @Test
    void importLandsInTheCallersOrgOnly() throws Exception {
        h.f.directory.addTeam(h.f.orgB, "payments");
        h.f.directory.addTeam(h.f.orgB, "platform");
        h.as(h.f.orgB, h.f.admin);
        yaml("", YAML).andExpect(status().isOk());
        assertThat(total()).isZero();
        assertThat(h.f.catalog.search(h.f.orgB, ServiceQuery.firstPage()).total()).isEqualTo(2);
    }
}
