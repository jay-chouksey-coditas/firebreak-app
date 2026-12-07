package com.firebreak.people.api.spi;

/** Thrown by an OnCallProvider when the tool does not know the on-call reference (decision D3). */
public class OnCallReferenceNotFoundException extends RuntimeException {

    public OnCallReferenceNotFoundException(String message) {
        super(message);
    }
}
