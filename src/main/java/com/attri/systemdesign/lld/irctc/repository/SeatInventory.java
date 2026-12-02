package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;
import com.attri.systemdesign.lld.irctc.exception.SeatUnavailableException;
import com.attri.systemdesign.lld.irctc.model.RouteSegment;
import com.attri.systemdesign.lld.irctc.model.Seat;
import com.attri.systemdesign.lld.irctc.model.SeatState;
import com.attri.systemdesign.lld.irctc.policy.SeatOccupancyPolicy;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The seats of a single run - the PRD's {@code SeatInventory} table, scoped to a run rather than to
 * the schedule template, and the only place availability is decided.
 *
 * <h2>Concurrency</h2>
 * There is no inventory-wide lock. Each {@link Seat} guards itself with a compare-and-set, so two
 * riders racing for seat {@code S1-07} contend on that one reference while every other seat on the
 * train proceeds untouched. That is the difference between a train-level bottleneck and a seat-level
 * one during a Tatkal-style rush.
 *
 * <h2>Multi-seat holds are not atomic - they are compensated</h2>
 * A family booking four seats issues four independent claims. If the fourth fails, the three
 * already taken are released again and the whole request is rejected, so the rider never ends up
 * with a partial family booking. Briefly holding seats it then gives back is the price of not
 * taking a lock across the whole run; the window is microseconds and a competing rider that sees
 * those seats as taken simply retries against refreshed availability.
 */
public final class SeatInventory {

    private final String trainRunId;
    private final Map<String, Seat> seatsByNumber;
    /** Coach order, kept separately because the seat map itself is unordered. */
    private final List<String> seatOrder;
    private final SeatOccupancyPolicy occupancyPolicy;

    public SeatInventory(String trainRunId, List<String> seatNumbers, SeatOccupancyPolicy occupancyPolicy) {
        this.trainRunId = trainRunId;
        this.occupancyPolicy = occupancyPolicy;
        Map<String, Seat> seats = new LinkedHashMap<>();
        seatNumbers.forEach(number -> seats.put(number, new Seat(number)));
        this.seatsByNumber = Map.copyOf(seats);
        this.seatOrder = List.copyOf(seats.keySet());
    }

    public String trainRunId() {
        return trainRunId;
    }

    public int totalSeats() {
        return seatOrder.size();
    }

    /** Free seats for {@code segment} at {@code now}, in coach order. */
    public List<String> availableSeats(RouteSegment segment, LocalDateTime now) {
        Predicate<SeatState> blocks = blocksFor(segment);
        List<String> free = new ArrayList<>();
        for (String number : seatOrder) {
            if (seatsByNumber.get(number).isFreeFor(now, blocks)) {
                free.add(number);
            }
        }
        return free;
    }

    public int availableSeatCount(RouteSegment segment, LocalDateTime now) {
        Predicate<SeatState> blocks = blocksFor(segment);
        int free = 0;
        for (Seat seat : seatsByNumber.values()) {
            if (seat.isFreeFor(now, blocks)) {
                free++;
            }
        }
        return free;
    }

    /**
     * Claims every requested seat for {@code bookingId}, or none of them.
     *
     * @throws SeatUnavailableException if any seat was taken first; already-claimed seats are rolled back
     */
    public List<String> hold(String bookingId, Collection<String> seatNumbers, RouteSegment segment,
                             LocalDateTime expiresAt, LocalDateTime now) {
        List<String> requested = List.copyOf(new LinkedHashSet<>(seatNumbers));
        if (requested.isEmpty()) {
            throw new InvalidRequestException("Name at least one seat to hold");
        }
        requested.forEach(this::requireSeat);

        Predicate<SeatState> blocks = blocksFor(segment);
        List<String> claimed = new ArrayList<>(requested.size());
        for (String number : requested) {
            if (seatsByNumber.get(number).tryHold(bookingId, segment, expiresAt, now, blocks)) {
                claimed.add(number);
                continue;
            }
            release(bookingId, claimed);
            throw new SeatUnavailableException(
                    "Seat " + number + " on run " + trainRunId + " is no longer available", List.of(number));
        }
        return claimed;
    }

    /**
     * Claims any {@code count} free seats - what a rider who cares about "two seats together on
     * this train" rather than about seat numbers actually wants.
     */
    public List<String> holdAny(String bookingId, int count, RouteSegment segment,
                                LocalDateTime expiresAt, LocalDateTime now) {
        if (count <= 0) {
            throw new InvalidRequestException("Seat count must be positive, got " + count);
        }
        Predicate<SeatState> blocks = blocksFor(segment);
        List<String> claimed = new ArrayList<>(count);
        for (String number : seatOrder) {
            if (seatsByNumber.get(number).tryHold(bookingId, segment, expiresAt, now, blocks)) {
                claimed.add(number);
                if (claimed.size() == count) {
                    return claimed;
                }
            }
        }
        release(bookingId, claimed);
        throw new SeatUnavailableException(
                "Run " + trainRunId + " no longer has " + count + " seats free for " + segment, List.of());
    }

    /**
     * Promotes this booking's holds to {@code BOOKED}.
     *
     * @return {@code true} only if every seat was still held by this booking
     */
    public boolean confirm(String bookingId, Collection<String> seatNumbers, LocalDateTime now) {
        boolean allConfirmed = true;
        for (String number : seatNumbers) {
            allConfirmed &= requireSeat(number).tryConfirm(bookingId, now);
        }
        return allConfirmed;
    }

    /** Returns the seats this booking still owns to the pool; seats it no longer owns are left alone. */
    public int release(String bookingId, Collection<String> seatNumbers) {
        int released = 0;
        for (String number : seatNumbers) {
            if (requireSeat(number).release(bookingId)) {
                released++;
            }
        }
        return released;
    }

    public Seat requireSeat(String seatNumber) {
        Seat seat = seatsByNumber.get(seatNumber);
        if (seat == null) {
            throw new InvalidRequestException("Seat " + seatNumber + " does not exist on run " + trainRunId);
        }
        return seat;
    }

    private Predicate<SeatState> blocksFor(RouteSegment segment) {
        return occupant -> occupancyPolicy.blocks(occupant, segment);
    }
}
