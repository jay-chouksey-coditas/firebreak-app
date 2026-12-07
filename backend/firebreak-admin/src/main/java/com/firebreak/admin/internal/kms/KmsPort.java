package com.firebreak.admin.internal.kms;

import com.firebreak.common.OrgId;

/**
 * Encrypts small secrets at rest (vault values now; TOTP secrets and SSO client secrets later). A real KMS adapter
 * is supplied outside this module; {@link LocalKms} is the development fallback.
 */
public interface KmsPort {

    /** @return an opaque, text-safe ciphertext */
    String encrypt(OrgId org, String plaintext);

    String decrypt(OrgId org, String ciphertext);
}
