package com.attri.systemdesign.lld.irctc.model;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * One seat on one run, and the unit the double-booking guarantee is built on.
 *
 * <h2>Why compare-and-set</h2>
 * The PRD calls for optimistic locking: read the row with its {@code version}, then
 * {@code UPDATE ... WHERE id = ? AND version = ?}; a zero-row update means another rider won the
 * race. An {@link AtomicReference} over an immutable {@link SeatState} is the in-memory version of
 * exactly that, with the read-check-write collapsed into one indivisible step. No seat is ever
 * locked, so riders competing for <em>different</em> seats never wait on each other - which is the
 * entire point, since contention is per seat, not per train.
 *
 * <h2>Why a predicate rather than "is it free"</h2>
 * Whether an existing occupant blocks a new request is a policy decision (whole-run in V1,
 * segment-overlap later), and it has to be evaluated <em>inside</em> the CAS loop to stay atomic.
 * Passing it in keeps the rule pluggable without this class knowing about the policy package.
 */
public final class Seat {

    private final String seatNumber;
    private final AtomicReference<SeatState> state;

    public Seat(String seatNumber) {
        this.seatNumber = seatNumber;
        this.state = new AtomicReference<>(SeatState.available(0L));
    }

    public String seatNumber() {
        return seatNumber;
    }

    public SeatState state() {
        return state.get();
    }

    /** True when no <em>active</em> occupant blocks the request at {@code now}. */
    public boolean isFreeFor(LocalDateTime now, Predicate<SeatState> blocksRequest) {
        return !occupied(state.get(), now, blocksRequest);
    }

    /**
     * Atomically claims the seat for {@code bookingId} until {@code expiresAt}.
     *
     * @return {@code false} if an active occupant blocks the request - the caller lost the race and
     *         should be told "seat no longer available" with refreshed inventory
     */
    public boolean tryHold(String bookingId, RouteSegment segment, LocalDateTime expiresAt,
                           LocalDateTime now, Predicate<SeatState> blocksRequest) {
        while (true) {
            SeatState current = state.get();
            if (occupied(current, now, blocksRequest)) {
                return false;
            }
            // Losing the CAS means someone changed the seat first; re-read and re-judge rather than
            // failing outright, so an unrelated write (a release next door) does not reject a rider.
            if (state.compareAndSet(current, SeatState.held(bookingId, segment, expiresAt, current.version() + 1))) {
                return true;
            }
        }
    }

    /** Promotes this booking's live hold to {@code BOOKED}; fails if the hold lapsed or was taken over. */
    public boolean tryConfirm(String bookingId, LocalDateTime now) {
        while (true) {
            SeatState current = state.get();
            if (!current.isHeldBy(bookingId) || !current.isActiveAt(now)) {
                return false;
            }
            if (state.compareAndSet(current, SeatState.booked(bookingId, current.segment(), current.version() + 1))) {
                return true;
            }
        }
    }

    /**
     * Returns the seat to the pool, but only if this booking still owns it - a late release from an
     * expired hold must never evict the rider who booked the seat afterwards.
     */
    public boolean release(String bookingId) {
        while (true) {
            SeatState current = state.get();
            if (!current.isOwnedBy(bookingId)) {
                return false;
            }
            if (state.compareAndSet(current, SeatState.available(current.version() + 1))) {
                return true;
            }
        }
    }

    private static boolean occupied(SeatState current, LocalDateTime now, Predicate<SeatState> blocksRequest) {
        return current.isActiveAt(now) && blocksRequest.test(current);
    }

    @Override
    public String toString() {
        SeatState current = state.get();
        return seatNumber + "[" + current.status() + " v" + current.version() + "]";
    }
}
