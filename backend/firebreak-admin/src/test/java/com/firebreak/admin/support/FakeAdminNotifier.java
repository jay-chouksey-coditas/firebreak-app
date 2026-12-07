package com.firebreak.admin.support;

import com.firebreak.admin.api.spi.AdminNotice;
import com.firebreak.admin.api.spi.AdminNotifier;
import com.firebreak.common.OrgId;
import java.util.ArrayList;
import java.util.List;

/** Records notices; can be told to fail. */
public class FakeAdminNotifier implements AdminNotifier {

    public record Sent(OrgId org, AdminNotice notice) {}

    public final List<Sent> sent = new ArrayList<>();
    private RuntimeException failure;

    public void failWith(RuntimeException e) {
        this.failure = e;
    }

    public void reset() {
        sent.clear();
        failure = null;
    }

    @Override
    public void notifyAdmins(OrgId org, AdminNotice notice) {
        if (failure != null) {
            throw failure;
        }
        sent.add(new Sent(org, notice));
    }
}
