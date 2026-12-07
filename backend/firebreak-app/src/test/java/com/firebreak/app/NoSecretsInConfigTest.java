package com.firebreak.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** TC-APP-BOOT-010 (NFR-06): no secret value is committed in any application config; secrets come from the environment. */
class NoSecretsInConfigTest {

    private static final Pattern SECRET_KEY = Pattern.compile("(?i).*(password|secret|token|api-?key).*");

    static List<String> violations(Properties props) {
        List<String> found = new ArrayList<>();
        for (String key : props.stringPropertyNames()) {
            String value = props.getProperty(key).strip();
            if (SECRET_KEY.matcher(key).matches() && !value.isEmpty() && !(value.startsWith("${") && value.endsWith("}"))) {
                found.add(key);
            }
        }
        return found;
    }

    @Test
    void noApplicationYamlCarriesASecretValue() throws Exception {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:application*.yml");
        assertThat(files).isNotEmpty();
        for (Resource file : files) {
            YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
            yaml.setResources(file);
            Properties props = yaml.getObject();
            assertThat(violations(props)).as(file.getDescription()).isEmpty();
        }
    }

    @Test
    void theScanFlagsRealLookingSecrets() {
        Properties bad = new Properties();
        bad.setProperty("spring.datasource.password", "hunter2");
        bad.setProperty("firebreak.api-key", "abc");
        bad.setProperty("spring.datasource.url", "jdbc:postgresql://h/db");
        bad.setProperty("spring.datasource.username", "${FIREBREAK_DB_USER:firebreak}");
        bad.setProperty("ok.password", "${FIREBREAK_PASSWORD:}");
        assertThat(violations(bad)).containsExactlyInAnyOrder("spring.datasource.password", "firebreak.api-key");
    }
}
