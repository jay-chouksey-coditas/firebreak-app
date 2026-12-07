package com.firebreak.app.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.web.util.matcher.IpAddressMatcher;

/**
 * Whether a request comes from the internal network. Uses the socket's remote address only: forwarding headers are
 * trusted only if the servlet container is configured to rewrite the address (e.g. Tomcat's remote IP valve behind a
 * known proxy), never read here.
 */
public final class InternalNetworkMatcher {

    private final List<IpAddressMatcher> ranges;

    public InternalNetworkMatcher(List<String> cidrs) {
        this.ranges = cidrs.stream().map(String::strip).filter(s -> !s.isEmpty()).map(IpAddressMatcher::new).toList();
    }

    public boolean matches(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (remote == null) {
            return false;
        }
        for (IpAddressMatcher range : ranges) {
            try {
                if (range.matches(remote)) {
                    return true;
                }
            } catch (IllegalArgumentException e) {
                // an address that cannot be parsed is not internal
            }
        }
        return false;
    }
}
