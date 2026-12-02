package com.attri.systemdesign.lld.irctc.service;

import com.attri.systemdesign.lld.irctc.exception.HoldExpiredException;
import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;
import com.attri.systemdesign.lld.irctc.exception.PermissionDeniedException;
import com.attri.systemdesign.lld.irctc.exception.ResourceNotFoundException;
import com.attri.systemdesign.lld.irctc.model.Booking;
import com.attri.systemdesign.lld.irctc.model.BookingStatus;
import com.attri.systemdesign.lld.irctc.model.RouteSegment;
import com.attri.systemdesign.lld.irctc.model.RouteStop;
import com.attri.systemdesign.lld.irctc.model.RunKey;
import com.attri.systemdesign.lld.irctc.model.Schedule;
import com.attri.systemdesign.lld.irctc.model.Train;
import com.attri.systemdesign.lld.irctc.model.TrainRun;
import com.attri.systemdesign.lld.irctc.repository.BookingRepository;
import com.attri.systemdesign.lld.irctc.repository.SeatInventory;
import com.attri.systemdesign.lld.irctc.repository.SeatInventoryRegistry;
import com.attri.systemdesign.lld.irctc.repository.TrainRunRepository;
import com.attri.systemdesign.lld.irctc.util.IdempotencyStore;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Hold, confirm, cancel (FR6-FR9) - the write path, and the only place that materialises runs.
 *
 * <h2>Why hold-then-confirm</h2>
 * Payment takes seconds and can fail. Holding the seat for a short TTL means a rider's checkout
 * does not block other riders indefinitely, and an abandoned checkout needs no cleanup: an expired
 * hold stops occupying the seat the moment its TTL passes, whether or not anything sweeps it
 * ({@link com.attri.systemdesign.lld.irctc.model.SeatState#isActiveAt}). The sweeper here only
 * tidies booking rows so a rider's history says {@code EXPIRED} rather than a stale {@code HELD}.
 *
 * <h2>Ordering</h2>
 * Everything cheap - user, schedule, segment, departure in the future, run not cancelled - is
 * checked before any seat is touched, so a rejected request never disturbs inventory. Seats are
 * claimed before the booking row is written, because a booking that exists without its seats is a
 * lie, while seats held without a booking row would simply lapse at the TTL.
 */
public final class BookingService {

    private static final Duration DEFAULT_HOLD_TTL = Duration.ofMinutes(10);

    private final BookingRepository bookingRepository;
    private final TrainRunRepository trainRunRepository;
    private final SeatInventoryRegistry inventories;
    private final AdminService catalogue;
    private final UserService userService;
    private final IdempotencyStore idempotency;
    private final Clock clock;
    private final Duration holdTtl;

    public BookingService(BookingRepository bookingRepository, TrainRunRepository trainRunRepository,
                          SeatInventoryRegistry inventories, AdminService catalogue, UserService userService,
                          IdempotencyStore idempotency, Clock clock, Duration holdTtl) {
        this.bookingRepository = bookingRepository;
        this.trainRunRepository = trainRunRepository;
        this.inventories = inventories;
        this.catalogue = catalogue;
        this.userService = userService;
        this.idempotency = idempotency;
        this.clock = clock;
        this.holdTtl = holdTtl == null ? DEFAULT_HOLD_TTL : holdTtl;
    }

    public Duration holdTtl() {
        return holdTtl;
    }

    /**
     * FR6: holds the named seats for {@code holdTtl}.
     * <p>
     * Retrying with the same {@code idempotencyKey} returns the original hold instead of claiming a
     * second set of seats - the difference between a double-tapped button costing a rider two seats
     * and costing them nothing.
     *
     * @throws com.attri.systemdesign.lld.irctc.exception.SeatUnavailableException if another rider won the race
     */
    public Booking hold(String userId, String trainRunId, String fromStation, String toStation,
                        Collection<String> seatNumbers, String idempotencyKey) {
        return idempotency.execute("hold", idempotencyKey,
                () -> createHold(userId, trainRunId, fromStation, toStation, seatNumbers, 0));
    }

    /** As {@link #hold}, for a rider who wants {@code seatCount} seats and does not care which. */
    public Booking holdAny(String userId, String trainRunId, String fromStation, String toStation,
                           int seatCount, String idempotencyKey) {
        return idempotency.execute("hold", idempotencyKey,
                () -> createHold(userId, trainRunId, fromStation, toStation, null, seatCount));
    }

    private Booking createHold(String userId, String trainRunId, String fromStation, String toStation,
                               Collection<String> seatNumbers, int seatCount) {
        userService.requireUser(userId);
        LocalDateTime now = LocalDateTime.now(clock);
        RunContext context = resolveRun(trainRunId, fromStation, toStation, now);

        String bookingId = UUID.randomUUID().toString();
        LocalDateTime expiresAt = now.plus(holdTtl);
        List<String> claimed = seatNumbers == null
                ? context.inventory().holdAny(bookingId, seatCount, context.segment(), expiresAt, now)
                : context.inventory().hold(bookingId, seatNumbers, context.segment(), expiresAt, now);

        Booking booking = new Booking(bookingId, userId, context.run().id(), context.train().id(),
                context.fromStop().stationCode(), context.toStop().stationCode(), context.segment(),
                claimed, context.departure(), now, expiresAt);
        return bookingRepository.save(booking);
    }

    /**
     * FR7: turns a live hold into a confirmed booking, post-payment.
     * <p>
     * A repeat call with the same key returns the same booking; a repeat with a fresh key on an
     * already-confirmed booking is also answered rather than rejected, because "the payment webhook
     * fired twice" must not look like an error to the rider.
     *
     * @throws HoldExpiredException if the TTL lapsed first - the seats are already back in the pool
     */
    public Booking confirm(String userId, String bookingId, String idempotencyKey) {
        return idempotency.execute("confirm", idempotencyKey, () -> {
            Booking booking = requireOwnedBooking(userId, bookingId);
            LocalDateTime now = LocalDateTime.now(clock);

            if (booking.isConfirmed()) {
                return booking;
            }
            if (!booking.isHeld()) {
                throw new InvalidRequestException("Booking " + bookingId + " is " + booking.status()
                        + " and can no longer be confirmed");
            }

            SeatInventory inventory = inventoryFor(booking);
            Set<String> seats = booking.activeSeats();
            if (booking.isHoldExpiredAt(now) || !inventory.confirm(bookingId, seats, now)) {
                // Either the TTL passed or the seats were re-sold after it did. Same outcome for the
                // rider, and the booking row is closed out so it cannot linger as a phantom hold.
                abandon(booking, inventory, now);
                throw new HoldExpiredException("The hold on booking " + bookingId + " expired at "
                        + booking.holdExpiresAt() + "; please search again");
            }
            if (!booking.markConfirmed(now)) {
                inventory.release(bookingId, seats);
                throw new InvalidRequestException("Booking " + bookingId + " changed state concurrently");
            }
            return booking;
        });
    }

    /** FR9: cancels the whole booking and returns every seat to the pool. */
    public Booking cancel(String userId, String bookingId) {
        Booking booking = requireOwnedBooking(userId, bookingId);
        LocalDateTime now = LocalDateTime.now(clock);

        Set<String> released = booking.cancelAll(now);
        if (released.isEmpty()) {
            throw new InvalidRequestException("Booking " + bookingId + " is already " + booking.status());
        }
        inventoryFor(booking).release(bookingId, released);
        return booking;
    }

    /**
     * Cancels part of a multi-seat booking (PRD edge case).
     * <p>
     * Only the named seats go back on sale; the rest of the party keeps travelling. The booking
     * closes itself once nothing is left, so there is no "confirmed booking with zero seats" state.
     */
    public Booking cancelSeats(String userId, String bookingId, Collection<String> seatNumbers) {
        Booking booking = requireOwnedBooking(userId, bookingId);
        LocalDateTime now = LocalDateTime.now(clock);

        Set<String> released = booking.cancelSeats(seatNumbers, now);
        if (released.isEmpty()) {
            throw new InvalidRequestException("Booking " + bookingId + " is already " + booking.status());
        }
        inventoryFor(booking).release(bookingId, released);
        return booking;
    }

    /**
     * FR8: closes out holds whose TTL has passed.
     * <p>
     * Availability does not depend on this running - a lapsed hold already stops blocking the seat -
     * so the sweeper is a bookkeeping job, not part of the correctness argument. Running it late
     * costs nothing; not running it only leaves stale {@code HELD} rows in booking history.
     *
     * @return how many holds were closed out
     */
    public int releaseExpiredHolds() {
        LocalDateTime now = LocalDateTime.now(clock);
        int expired = 0;
        for (Booking booking : bookingRepository.findByStatus(BookingStatus.HELD)) {
            Set<String> released = booking.markExpired(now);
            if (!released.isEmpty()) {
                inventoryFor(booking).release(booking.id(), released);
                expired++;
            }
        }
        return expired;
    }

    public List<Booking> bookingsOf(String userId) {
        userService.requireUser(userId);
        return bookingRepository.findByUserId(userId);
    }

    public Booking requireBooking(String bookingId) {
        return bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
    }

    private Booking requireOwnedBooking(String userId, String bookingId) {
        Booking booking = requireBooking(bookingId);
        if (!booking.userId().equals(userId)) {
            throw new PermissionDeniedException("Booking " + bookingId + " does not belong to user " + userId);
        }
        return booking;
    }

    /** Closes out a hold that lost its seats, releasing anything it still owns. */
    private void abandon(Booking booking, SeatInventory inventory, LocalDateTime now) {
        Set<String> released = booking.markExpired(now);
        if (released.isEmpty()) {
            released = booking.cancelAll(now);
        }
        inventory.release(booking.id(), released);
    }

    private SeatInventory inventoryFor(Booking booking) {
        RunKey key = RunKey.parse(booking.trainRunId());
        Train train = catalogue.requireTrain(booking.trainId());
        return inventories.forRun(trainRunRepository.findOrCreate(key, train.id()), train);
    }

    /**
     * Resolves everything a write needs from a run id, and rejects the request if any of it is
     * wrong - before a single seat is touched.
     */
    private RunContext resolveRun(String trainRunId, String fromStation, String toStation, LocalDateTime now) {
        RunKey key = RunKey.parse(trainRunId);
        Schedule schedule = catalogue.requireSchedule(key.scheduleId());
        if (!schedule.runsOn(key.runDate())) {
            throw new InvalidRequestException("This train does not run on " + key.runDate()
                    + " (" + schedule.daysOfWeek() + ", valid " + schedule.validFrom() + " to " + schedule.validTo() + ")");
        }

        RouteSegment segment = schedule.requireSegment(fromStation, toStation);
        RouteStop fromStop = schedule.stops().get(segment.fromSequence());
        RouteStop toStop = schedule.stops().get(segment.toSequence());

        LocalDateTime departure = schedule.departureFrom(fromStop, key.runDate());
        if (!departure.isAfter(now)) {
            throw new InvalidRequestException("The train departs " + fromStop.stationCode() + " at "
                    + departure + ", which has already passed");
        }

        Train train = catalogue.requireTrain(schedule.trainId());
        TrainRun run = trainRunRepository.findOrCreate(key, train.id());
        if (run.isCancelled()) {
            throw new InvalidRequestException("Run " + run.id() + " has been cancelled by the operator");
        }
        return new RunContext(run, train, segment, fromStop, toStop, departure,
                inventories.forRun(run, train));
    }

    /** Everything resolved from one run id, so the write path does each lookup exactly once. */
    private record RunContext(TrainRun run, Train train, RouteSegment segment, RouteStop fromStop,
                              RouteStop toStop, LocalDateTime departure, SeatInventory inventory) {
    }
}
