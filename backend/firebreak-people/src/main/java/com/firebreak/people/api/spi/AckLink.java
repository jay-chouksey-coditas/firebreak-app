package com.firebreak.people.api.spi;

/** One-tap acknowledgement link for one recipient; url ends in /pages/{id}/ack?token=... */
public record AckLink(String url, String token) {
}
