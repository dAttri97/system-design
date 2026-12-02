package com.attri.systemdesign.lld.irctc.model;

/**
 * A booking's lifecycle. {@code HELD} is the pre-payment state carrying a TTL; everything else is
 * terminal from the rider's point of view.
 */
public enum BookingStatus {
    HELD,
    CONFIRMED,
    /** The TTL elapsed before confirmation; seats were already back in the pool. */
    EXPIRED,
    CANCELLED
}
