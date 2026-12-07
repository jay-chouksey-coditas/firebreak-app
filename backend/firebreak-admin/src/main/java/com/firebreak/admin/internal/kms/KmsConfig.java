package com.firebreak.admin.internal.kms;

import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Supplies a development {@link KmsPort} when none is provided. Set {@code firebreak.admin.kms.local-key} (base64,
 * 32 bytes) to keep encrypted values across restarts; without it a throwaway key is used and a warning is logged.
 * Real environments provide their own KmsPort bean.
 */
@Configuration(proxyBeanMethods = false)
class KmsConfig {

    private static final Logger LOG = LoggerFactory.getLogger(KmsConfig.class);

    @Bean
    @ConditionalOnMissingBean(KmsPort.class)
    KmsPort localKms(@Value("${firebreak.admin.kms.local-key:}") String base64Key) {
        if (base64Key.isBlank()) {
            LOG.warn("No KmsPort and no firebreak.admin.kms.local-key: using a throwaway key. "
                    + "Encrypted values will not survive a restart. Do not run like this in production.");
            return LocalKms.ephemeral();
        }
        return new LocalKms(Base64.getDecoder().decode(base64Key));
    }
}
