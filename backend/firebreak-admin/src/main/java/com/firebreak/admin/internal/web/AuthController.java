package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.auth.AccountService;
import com.firebreak.admin.internal.auth.LoginService;
import com.firebreak.admin.internal.auth.PasswordResetService;
import com.firebreak.admin.internal.auth.SessionService;
import com.firebreak.admin.internal.auth.TotpService;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Login, logout, TOTP, password reset and accepting an invite (specs 7.1). Responses never name which part failed. */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    static final String TOTP_REQUIRED_FOR_ADMIN = "TOTP_REQUIRED_FOR_ADMIN";
    static final String INVALID_TOTP = "INVALID_TOTP";

    record LoginRequest(String email, String password, String totpCode) {}

    record LoginResponse(String status, String sessionToken) {}

    record EnrolmentResponse(String secret, String otpauthUri) {}

    record CodeRequest(String code) {}

    record EmailRequest(String email) {}

    record ResetConfirmRequest(String token, String newPassword) {}

    record AcceptInviteRequest(String token, String password) {}

    private final LoginService login;
    private final SessionService sessions;
    private final TotpService totp;
    private final PasswordResetService resets;
    private final AccountService accounts;
    private final UserService users;

    AuthController(LoginService login, SessionService sessions, TotpService totp, PasswordResetService resets,
            AccountService accounts, UserService users) {
        this.login = login;
        this.sessions = sessions;
        this.totp = totp;
        this.resets = resets;
        this.accounts = accounts;
        this.users = users;
    }

    @Public
    @PostMapping("/login")
    LoginResponse login(@RequestBody LoginRequest body, HttpServletRequest request) {
        var r = login.login(body.email(), body.password(), body.totpCode(), request.getRemoteAddr());
        return new LoginResponse(r.status().name(), r.sessionToken());
    }

    @Authenticated(enrolmentAllowed = true)
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(Caller caller) {
        sessions.invalidate(caller.sessionToken());
    }

    @Authenticated(enrolmentAllowed = true)
    @PostMapping("/totp/enroll")
    EnrolmentResponse enrol(Caller caller) {
        UserRecord me = users.get(caller.org(), caller.requireUser());
        var e = totp.enrol(caller.org(), me.id(), me.email());
        return new EnrolmentResponse(e.secret(), e.otpauthUri());
    }

    @Authenticated(enrolmentAllowed = true)
    @PostMapping("/totp/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verify(Caller caller, @RequestBody CodeRequest body) {
        if (!totp.confirmEnrolment(caller.org(), caller.requireUser(), body.code())) {
            throw ValidationException.withCode(INVALID_TOTP, "The code is not valid", List.of());
        }
        sessions.liftEnrolmentOnly(caller.requireUser());
    }

    /** Admins cannot remove TOTP: it is required for them (B1). */
    @Authenticated
    @DeleteMapping("/totp")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeTotp(Caller caller) {
        if (caller.role() == OrgRole.ADMIN) {
            throw ForbiddenException.withCode(TOTP_REQUIRED_FOR_ADMIN, "Admins must keep two-step sign-in on");
        }
        totp.remove(caller.requireUser());
    }

    /** Always 202, whether or not the email belongs to anyone. */
    @Public
    @PostMapping("/password-reset")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestReset(@RequestBody EmailRequest body) {
        resets.request(body.email());
    }

    @Public
    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmReset(@RequestBody ResetConfirmRequest body) {
        resets.confirm(body.token(), body.newPassword());
    }

    @Public
    @PostMapping("/invite/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void acceptInvite(@RequestBody AcceptInviteRequest body) {
        accounts.acceptInvite(body.token(), body.password());
    }
}
