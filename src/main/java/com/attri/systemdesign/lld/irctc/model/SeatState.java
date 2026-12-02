package com.attri.systemdesign.lld.irctc.model;

import java.time.LocalDateTime;

/**
 * The whole mutable state of one seat, as a single immutable value.
 * <p>
 * Bundling status, owner, travelled segment, TTL and {@code version} into one object is what makes
 * the optimistic update a single compare-and-set: there is no window in which a seat is "booked by
 * nobody" or "held with last request's expiry". {@code version} is the PRD's
 * {@code SeatInventory.version} - every transition bumps it, so a stale writer's CAS fails exactly
 * like a zero-row {@code UPDATE ... WHERE version = ?}.
 */
public record SeatState(SeatStatus status,
                        String bookingId,
                        RouteSegment segment,
                        LocalDateTime holdExpiresAt,
                        long version) {

    public static SeatState available(long version) {
        return new SeatState(SeatStatus.AVAILABLE, null, null, null, version);
    }

    public static SeatState held(String bookingId, RouteSegment segment, LocalDateTime expiresAt, long version) {
        return new SeatState(SeatStatus.HELD, bookingId, segment, expiresAt, version);
    }

    public static SeatState booked(String bookingId, RouteSegment segment, long version) {
        return new SeatState(SeatStatus.BOOKED, bookingId, segment, null, version);
    }

    /**
     * Whether this state still occupies the seat at {@code now}.
     * <p>
     * An expired hold is treated as free without anyone rewriting it (FR8). Expiry is evaluated on
     * read instead of by a background job, so a lapsed hold cannot keep a seat off the market just
     * because a sweeper is behind; the sweeper that does exist only tidies booking rows.
     */
    public boolean isActiveAt(LocalDateTime now) {
        return switch (status) {
            case AVAILABLE -> false;
            case BOOKED -> true;
            case HELD -> holdExpiresAt != null && now.isBefore(holdExpiresAt);
        };
    }

    public boolean isHeldBy(String candidateBookingId) {
        return status == SeatStatus.HELD && bookingId != null && bookingId.equals(candidateBookingId);
    }

    public boolean isOwnedBy(String candidateBookingId) {
        return bookingId != null && bookingId.equals(candidateBookingId);
    }
}
