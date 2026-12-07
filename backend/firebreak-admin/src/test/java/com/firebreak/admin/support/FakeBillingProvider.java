package com.firebreak.admin.support;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.spi.BillingProvider;
import com.firebreak.common.OrgId;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/** Records calls; can be told to fail, to prove billing never blocks a request. */
public class FakeBillingProvider implements BillingProvider {

    public record SeatRequest(OrgId org, int seats) {}

    public record PlanRequest(OrgId org, Plan plan) {}

    public final List<SeatRequest> seatRequests = new ArrayList<>();
    public final List<PlanRequest> planRequests = new ArrayList<>();
    private RuntimeException failure;

    public void failWith(RuntimeException e) {
        this.failure = e;
    }

    public void reset() {
        seatRequests.clear();
        planRequests.clear();
        failure = null;
    }

    private void maybeFail() {
        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public URI checkoutUrl(OrgId org, Plan plan, int seats) {
        maybeFail();
        return URI.create("https://billing.test/checkout?plan=" + plan + "&seats=" + seats);
    }

    @Override
    public void requestSeatQuantity(OrgId org, int seats) {
        maybeFail();
        seatRequests.add(new SeatRequest(org, seats));
    }

    @Override
    public void requestPlanChange(OrgId org, Plan plan) {
        maybeFail();
        planRequests.add(new PlanRequest(org, plan));
    }

    @Override
    public URI portalUrl(OrgId org) {
        maybeFail();
        return URI.create("https://billing.test/portal");
    }
}
