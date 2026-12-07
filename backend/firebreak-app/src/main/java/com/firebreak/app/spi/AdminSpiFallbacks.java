package com.firebreak.app.spi;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.spi.AdminNotice;
import com.firebreak.admin.api.spi.AdminNotifier;
import com.firebreak.admin.api.spi.AuthEmailSender;
import com.firebreak.admin.api.spi.BillingProvider;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Safe defaults for the admin SPIs until the real adapters (integrations module) are wired.
 * Each is replaced automatically when another bean of the same type exists. Nothing secret is logged.
 */
@Configuration(proxyBeanMethods = false)
class AdminSpiFallbacks {

    private static final Logger LOG = LoggerFactory.getLogger(AdminSpiFallbacks.class);

    @Bean
    @ConditionalOnMissingBean
    AuthEmailSender fallbackAuthEmailSender() {
        return new AuthEmailSender() {
            @Override public void sendInvite(OrgId org, UserId user, String email, URI link) {
                LOG.warn("No email adapter wired: invite for user {} not sent", user);
            }
            @Override public void sendPasswordReset(OrgId org, UserId user, String email, URI link) {
                LOG.warn("No email adapter wired: password reset for user {} not sent", user);
            }
            @Override public void sendLoginLink(OrgId org, UserId user, String email, URI link, IncidentId incident) {
                LOG.warn("No email adapter wired: login link for user {} not sent", user);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    AdminNotifier fallbackAdminNotifier() {
        return (OrgId org, AdminNotice notice) -> LOG.warn("No notifier wired: admin notice {} dropped", notice.kind());
    }

    @Bean
    @ConditionalOnMissingBean
    BillingProvider fallbackBillingProvider() {
        return new BillingProvider() {
            @Override public URI checkoutUrl(OrgId org, Plan plan, int seats) {
                throw new UnsupportedOperationException("No billing provider wired");
            }
            @Override public void requestSeatQuantity(OrgId org, int seats) {
                LOG.warn("No billing provider wired: seat quantity {} not sent", seats);
            }
            @Override public void requestPlanChange(OrgId org, Plan plan) {
                LOG.warn("No billing provider wired: plan change to {} not sent", plan);
            }
            @Override public URI portalUrl(OrgId org) {
                throw new UnsupportedOperationException("No billing provider wired");
            }
        };
    }
}
