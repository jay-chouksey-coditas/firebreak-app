package com.firebreak.people.api.spi;

/** Outcome of one direct delivery. */
public record DeliveryResult(boolean ok, String error) {

    public static DeliveryResult success() {
        return new DeliveryResult(true, null);
    }

    public static DeliveryResult failed(String error) {
        return new DeliveryResult(false, error);
    }
}
