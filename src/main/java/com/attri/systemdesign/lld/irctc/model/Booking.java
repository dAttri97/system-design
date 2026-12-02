package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * A rider's claim on one or more seats of one run, for one segment of its route.
 *
 * <h2>One entity, not two</h2>
 * A hold and a confirmed booking are the same row at different points of its lifecycle
 * (HELD -> CONFIRMED), which keeps {@code /bookings/hold} and {@code /bookings/confirm} operating
 * on one identity and makes "what did this rider try to book?" answerable after an expiry.
 *
 * <h2>Guarded transitions</h2>
 * Every state change is a synchronized method that returns what it actually did. Two threads
 * cancelling the same booking cannot both release the seats: exactly one gets a non-empty set back,
 * and only that caller touches inventory. Seats move from {@code activeSeats} to
 * {@code cancelledSeats} individually, which is what lets a rider drop one passenger from a
 * multi-seat booking and leave the rest confirmed (PRD edge case).
 */
public final class Booking {

    private final String id;
    private final String userId;
    private final String trainRunId;
    private final String trainId;
    private final String fromStation;
    private final String toStation;
    private final RouteSegment segment;
    private final LocalDateTime departure;
    private final LocalDateTime createdAt;
    private final LocalDateTime holdExpiresAt;

    private final Set<String> activeSeats = new LinkedHashSet<>();
    private final Set<String> cancelledSeats = new LinkedHashSet<>();

    private BookingStatus status = BookingStatus.HELD;
    private LocalDateTime confirmedAt;
    private LocalDateTime cancelledAt;

    public Booking(String id, String userId, String trainRunId, String trainId, String fromStation,
                   String toStation, RouteSegment segment, Collection<String> seats,
                   LocalDateTime departure, LocalDateTime createdAt, LocalDateTime holdExpiresAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.userId = Objects.requireNonNull(userId, "userId");
        this.trainRunId = Objects.requireNonNull(trainRunId, "trainRunId");
        this.trainId = trainId;
        this.fromStation = fromStation;
        this.toStation = toStation;
        this.segment = Objects.requireNonNull(segment, "segment");
        this.departure = departure;
        this.createdAt = createdAt;
        this.holdExpiresAt = Objects.requireNonNull(holdExpiresAt, "holdExpiresAt");
        if (seats == null || seats.isEmpty()) {
            throw new InvalidRequestException("A booking must cover at least one seat");
        }
        this.activeSeats.addAll(seats);
    }

    public String id() {
        return id;
    }

    public String userId() {
        return userId;
    }

    public String trainRunId() {
        return trainRunId;
    }

    public String trainId() {
        return trainId;
    }

    public String fromStation() {
        return fromStation;
    }

    public String toStation() {
        return toStation;
    }

    public RouteSegment segment() {
        return segment;
    }

    public LocalDateTime departure() {
        return departure;
    }

    public LocalDateTime createdAt() {
        return createdAt;
    }

    public LocalDateTime holdExpiresAt() {
        return holdExpiresAt;
    }

    public synchronized BookingStatus status() {
        return status;
    }

    public synchronized LocalDateTime confirmedAt() {
        return confirmedAt;
    }

    public synchronized LocalDateTime cancelledAt() {
        return cancelledAt;
    }

    /** Seats this booking still holds or has booked. */
    public synchronized Set<String> activeSeats() {
        return Set.copyOf(activeSeats);
    }

    public synchronized Set<String> cancelledSeats() {
        return Set.copyOf(cancelledSeats);
    }

    public synchronized boolean isHeld() {
        return status == BookingStatus.HELD;
    }

    public synchronized boolean isConfirmed() {
        return status == BookingStatus.CONFIRMED;
    }

    public synchronized boolean isHoldExpiredAt(LocalDateTime now) {
        return status == BookingStatus.HELD && !now.isBefore(holdExpiresAt);
    }

    /**
     * Moves a live hold to {@code CONFIRMED}.
     *
     * @return {@code true} if this call performed the transition
     */
    public synchronized boolean markConfirmed(LocalDateTime now) {
        if (status != BookingStatus.HELD || isHoldExpiredAt(now)) {
            return false;
        }
        status = BookingStatus.CONFIRMED;
        confirmedAt = now;
        return true;
    }

    /**
     * Marks a lapsed hold as {@code EXPIRED}.
     *
     * @return the seats this call is responsible for releasing, empty if the hold was not expired
     *         or another thread already expired it
     */
    public synchronized Set<String> markExpired(LocalDateTime now) {
        if (!isHoldExpiredAt(now)) {
            return Set.of();
        }
        status = BookingStatus.EXPIRED;
        Set<String> released = Set.copyOf(activeSeats);
        cancelledSeats.addAll(activeSeats);
        activeSeats.clear();
        return released;
    }

    /**
     * Drops {@code seats} from the booking; the booking itself is cancelled once nothing is left.
     *
     * @return the seats this call is responsible for releasing, empty if it lost a concurrent race
     */
    public synchronized Set<String> cancelSeats(Collection<String> seats, LocalDateTime now) {
        if (status != BookingStatus.HELD && status != BookingStatus.CONFIRMED) {
            return Set.of();
        }
        Set<String> requested = new LinkedHashSet<>(seats);
        if (requested.isEmpty()) {
            throw new InvalidRequestException("Name at least one seat to cancel");
        }
        if (!activeSeats.containsAll(requested)) {
            requested.removeAll(activeSeats);
            throw new InvalidRequestException(
                    "Booking " + id + " does not currently hold seat(s) " + requested);
        }
        activeSeats.removeAll(requested);
        cancelledSeats.addAll(requested);
        if (activeSeats.isEmpty()) {
            status = BookingStatus.CANCELLED;
            cancelledAt = now;
        }
        return requested;
    }

    /** Cancels every remaining seat. */
    public synchronized Set<String> cancelAll(LocalDateTime now) {
        if (status != BookingStatus.HELD && status != BookingStatus.CONFIRMED) {
            return Set.of();
        }
        return cancelSeats(Set.copyOf(activeSeats), now);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Booking booking && id.equals(booking.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }

    @Override
    public String toString() {
        return "Booking{" + id + ", run=" + trainRunId + ", " + fromStation + "->" + toStation
                + ", seats=" + activeSeats() + ", " + status() + "}";
    }
}
