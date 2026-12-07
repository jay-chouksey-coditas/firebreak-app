package com.firebreak.admin.internal.web;

import com.firebreak.admin.internal.auth.OneTimeLoginLinkService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** One-time sign-in links for people paged into an incident without an account (decision A7, specs 7.1). */
@RestController
@RequestMapping("/api/v1/auth/login-link")
class LoginLinkController {

    record EmailRequest(String email) {}

    /** {@code redirectTo} is where the web app sends the person next: their incident, or the home page. */
    record SignedInResponse(String sessionToken, String redirectTo) {}

    private final OneTimeLoginLinkService links;

    LoginLinkController(OneTimeLoginLinkService links) {
        this.links = links;
    }

    /** Always 202, so the answer never says which emails exist. */
    @Public
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    void request(@RequestBody EmailRequest body, HttpServletRequest request) {
        links.request(body.email(), request.getRemoteAddr());
    }

    @Public
    @GetMapping("/{token}")
    SignedInResponse use(@PathVariable String token) {
        var in = links.signIn(token);
        return new SignedInResponse(in.sessionToken(),
                in.incident().map(i -> "/incidents/" + i.value()).orElse("/"));
    }
}
