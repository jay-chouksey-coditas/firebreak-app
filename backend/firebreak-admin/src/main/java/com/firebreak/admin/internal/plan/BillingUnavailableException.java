package com.firebreak.admin.internal.plan;

import com.firebreak.common.FirebreakException;

/** The billing provider could not be reached. Answered with HTTP 503; the plan is never changed by this (NFR-02). */
public class BillingUnavailableException extends FirebreakException {

    public static final String CODE = "BILLING_UNAVAILABLE";

    public BillingUnavailableException(String message, Throwable cause) {
        super(CODE, message, cause);
    }
}
