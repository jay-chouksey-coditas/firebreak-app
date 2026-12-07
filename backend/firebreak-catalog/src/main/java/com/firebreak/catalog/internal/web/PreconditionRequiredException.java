package com.firebreak.catalog.internal.web;

import com.firebreak.common.FirebreakException;

/** A write that needs {@code If-Match} came without it (HTTP 428). */
class PreconditionRequiredException extends FirebreakException {

    static final String CODE = "PRECONDITION_REQUIRED";

    PreconditionRequiredException(String message) {
        super(CODE, message);
    }
}
