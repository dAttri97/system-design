package com.attri.systemdesign.lld.irctc.model;

public enum SeatStatus {
    AVAILABLE,
    /** Claimed by an unconfirmed booking; reverts to {@code AVAILABLE} once the TTL passes. */
    HELD,
    BOOKED
}
