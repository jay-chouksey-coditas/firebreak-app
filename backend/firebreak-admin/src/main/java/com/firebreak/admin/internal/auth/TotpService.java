package com.firebreak.admin.internal.auth;

import com.firebreak.admin.internal.kms.KmsPort;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Time-based one-time codes (RFC 6238: HMAC-SHA1, 6 digits, 30 second steps). A code is accepted for the current
 * step and the one either side (clock drift), and never twice: the last accepted step is stored (G-34). Secrets are
 * kept only as KMS ciphertext.
 */
@Service
public class TotpService {

    public static final int STEP_SECONDS = 30;
    public static final int DIGITS = 6;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    public record Enrolment(String secret, String otpauthUri) {}

    private final CredentialRepository credentials;
    private final KmsPort kms;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    TotpService(CredentialRepository credentials, KmsPort kms, Clock clock) {
        this.credentials = credentials;
        this.kms = kms;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ pure rules

    public static long stepOf(Instant at) {
        return Math.floorDiv(at.getEpochSecond(), STEP_SECONDS);
    }

    public static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int o = h[h.length - 1] & 0x0f;
            int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
            return String.format("%0" + DIGITS + "d", bin % (int) Math.pow(10, DIGITS));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The step the code matches, if it is within one step of {@code now} and later than {@code lastUsedStep}
     * (so a code can never be replayed). Empty otherwise.
     */
    public static OptionalLong matchStep(byte[] secret, String submitted, Instant now, Long lastUsedStep) {
        if (submitted == null || !submitted.matches("\\d{" + DIGITS + "}")) {
            return OptionalLong.empty();
        }
        long current = stepOf(now);
        for (long s = current - 1; s <= current + 1; s++) {
            if (lastUsedStep != null && s <= lastUsedStep) {
                continue;
            }
            if (MessageDigest.isEqual(code(secret, s).getBytes(StandardCharsets.UTF_8),
                    submitted.getBytes(StandardCharsets.UTF_8))) {
                return OptionalLong.of(s);
            }
        }
        return OptionalLong.empty();
    }

    public static String base32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                sb.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) {
            sb.append(ALPHABET.charAt((buffer << (5 - bits)) & 31));
        }
        return sb.toString();
    }

    public static byte[] fromBase32(String s) {
        ByteBuffer out = ByteBuffer.allocate(s.length() * 5 / 8 + 1);
        int buffer = 0;
        int bits = 0;
        for (char c : s.toCharArray()) {
            buffer = (buffer << 5) | ALPHABET.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.put((byte) ((buffer >> (bits - 8)) & 0xff));
                bits -= 8;
            }
        }
        byte[] r = new byte[out.position()];
        out.flip();
        out.get(r);
        return r;
    }

    // ------------------------------------------------------------------ enrolment and checks

    /** Starts enrolment: stores a fresh pending secret (replacing an earlier pending one). Not active until verified. */
    public Enrolment enrol(OrgId org, UserId user, String accountName) {
        byte[] secret = new byte[20];
        random.nextBytes(secret);
        String text = base32(secret);
        if (!credentials.setPendingTotp(user, kms.encrypt(org, text), Instant.now(clock))) {
            throw new IllegalStateException("User has no local credential");
        }
        String uri = "otpauth://totp/Firebreak:" + java.net.URLEncoder.encode(accountName, StandardCharsets.UTF_8)
                + "?secret=" + text + "&issuer=Firebreak&digits=" + DIGITS + "&period=" + STEP_SECONDS;
        return new Enrolment(text, uri);
    }

    /** Finishes enrolment when the code matches the pending secret. @return whether TOTP is now active */
    public boolean confirmEnrolment(OrgId org, UserId user, String submitted) {
        var cred = credentials.find(user).orElse(null);
        if (cred == null || cred.totpPending() == null) {
            return false;
        }
        byte[] secret = fromBase32(kms.decrypt(org, cred.totpPending()));
        OptionalLong step = matchStep(secret, submitted, Instant.now(clock), null);
        if (step.isEmpty()) {
            return false;
        }
        credentials.activateTotp(user, cred.totpPending(), step.getAsLong(), Instant.now(clock));
        return true;
    }

    public boolean isEnrolled(UserId user) {
        return credentials.find(user).map(c -> c.totpSecret() != null).orElse(false);
    }

    /** Checks a login code against the active secret and records the step so it cannot be used again. */
    public boolean verify(OrgId org, UserId user, String submitted) {
        var cred = credentials.find(user).orElse(null);
        if (cred == null || cred.totpSecret() == null) {
            return false;
        }
        byte[] secret = fromBase32(kms.decrypt(org, cred.totpSecret()));
        OptionalLong step = matchStep(secret, submitted, Instant.now(clock), cred.totpLastStep());
        // The conditional update makes a race between two uses of one code let only one through.
        return step.isPresent() && credentials.advanceTotpStep(user, step.getAsLong());
    }

    public void remove(UserId user) {
        credentials.clearTotp(user, Instant.now(clock));
    }
}
