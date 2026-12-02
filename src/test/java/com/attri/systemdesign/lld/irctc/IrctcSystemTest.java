package com.attri.systemdesign.lld.irctc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attri.systemdesign.lld.irctc.exception.HoldExpiredException;
import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;
import com.attri.systemdesign.lld.irctc.exception.IrctcException;
import com.attri.systemdesign.lld.irctc.exception.PermissionDeniedException;
import com.attri.systemdesign.lld.irctc.exception.SeatUnavailableException;
import com.attri.systemdesign.lld.irctc.model.Booking;
import com.attri.systemdesign.lld.irctc.model.BookingStatus;
import com.attri.systemdesign.lld.irctc.model.RouteStop;
import com.attri.systemdesign.lld.irctc.model.Schedule;
import com.attri.systemdesign.lld.irctc.model.SearchResult;
import com.attri.systemdesign.lld.irctc.model.Train;
import com.attri.systemdesign.lld.irctc.model.User;
import com.attri.systemdesign.lld.irctc.model.UserRole;
import com.attri.systemdesign.lld.irctc.policy.SegmentOverlapOccupancyPolicy;
import com.attri.systemdesign.lld.irctc.policy.WholeRunOccupancyPolicy;
import com.attri.systemdesign.lld.irctc.service.RunCancellation;
import com.attri.systemdesign.lld.irctc.util.MutableClock;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class IrctcSystemTest {

    private static final LocalDate TRAVEL_DATE = LocalDate.of(2026, 9, 25);
    private static final LocalDateTime NOW = LocalDate.of(2026, 9, 24).atTime(9, 0);
    private static final Duration HOLD_TTL = Duration.ofMinutes(10);

    private MutableClock clock;
    private IrctcSystem system;
    private User operator;
    private User asha;
    private User bhuvan;
    private Train train;
    private Schedule schedule;
    private String runId;

    @BeforeEach
    void setUp() {
        clock = MutableClock.at(NOW);
        system = new IrctcSystem(clock, HOLD_TTL, WholeRunOccupancyPolicy.INSTANCE);
        operator = system.users().register("Ops", "ops@ir.gov.in", UserRole.ADMIN);
        asha = system.users().register("Asha", "asha@example.com", UserRole.RIDER);
        bhuvan = system.users().register("Bhuvan", "bhuvan@example.com", UserRole.RIDER);

        seedStations(system, operator);
        train = system.admin().createTrain(operator.id(), "12301", "Howrah Rajdhani", 2, 12);
        schedule = dailySchedule(system, operator, train);
        runId = system.search().search("NDLS", "BPL", TRAVEL_DATE).get(0).trainRunId();
    }

    private static void seedStations(IrctcSystem target, User admin) {
        target.admin().registerStation(admin.id(), "NDLS", "New Delhi", "Delhi");
        target.admin().registerStation(admin.id(), "AGC", "Agra Cantt", "Agra");
        target.admin().registerStation(admin.id(), "JHS", "Jhansi Junction", "Jhansi");
        target.admin().registerStation(admin.id(), "BPL", "Bhopal Junction", "Bhopal");
    }

    private static Schedule dailySchedule(IrctcSystem target, User admin, Train train) {
        return target.admin().defineSchedule(admin.id(), train.id(), LocalTime.of(16, 55),
                EnumSet.allOf(DayOfWeek.class), TRAVEL_DATE.minusMonths(1), TRAVEL_DATE.plusMonths(1),
                List.of(new RouteStop("NDLS", 0, 0, 0),
                        new RouteStop("AGC", 1, 115, 120),
                        new RouteStop("JHS", 2, 285, 290),
                        new RouteStop("BPL", 3, 540, 540)));
    }

    @Test
    void searchMatchesSubRoutesButNotTheReverseDirectionOrNonRunningDays() {
        List<SearchResult> endToEnd = system.search().search("NDLS", "BPL", TRAVEL_DATE);
        assertThat(endToEnd).hasSize(1);
        assertThat(endToEnd.get(0).availableSeats()).isEqualTo(train.seatCount());
        assertThat(endToEnd.get(0).departure()).isEqualTo(TRAVEL_DATE.atTime(16, 55));
        assertThat(endToEnd.get(0).arrival()).isEqualTo(TRAVEL_DATE.plusDays(1).atTime(1, 55));

        assertThat(system.search().search("AGC", "BPL", TRAVEL_DATE)).hasSize(1);
        assertThat(system.search().search("BPL", "AGC", TRAVEL_DATE)).isEmpty();

        // A weekly train on some other weekday must not show up on the travel date.
        Train weekly = system.admin().createTrain(operator.id(), "12213", "Duronto", 1, 4);
        system.admin().defineSchedule(operator.id(), weekly.id(), LocalTime.of(6, 30),
                Set.of(TRAVEL_DATE.getDayOfWeek().plus(1)), TRAVEL_DATE.minusMonths(1), TRAVEL_DATE.plusMonths(1),
                List.of(new RouteStop("NDLS", 0, 0, 0), new RouteStop("BPL", 1, 480, 480)));
        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE)).hasSize(1);
        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE.plusDays(1))).hasSize(2);
    }

    @Test
    void searchNeverMaterialisesRunsSoBrowsingStaysReadOnly() {
        system.search().search("NDLS", "BPL", TRAVEL_DATE.plusDays(3));
        assertThat(system.admin().materialisedRuns()).isEmpty();

        system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-1");
        assertThat(system.admin().materialisedRuns()).hasSize(1);
    }

    @Test
    void holdThenConfirmTakesTheSeatOutOfInventory() {
        Booking booking = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-1");

        assertThat(booking.status()).isEqualTo(BookingStatus.HELD);
        assertThat(booking.holdExpiresAt()).isEqualTo(NOW.plus(HOLD_TTL));
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).doesNotContain("S1-01");
        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE).get(0).availableSeats())
                .isEqualTo(train.seatCount() - 1);

        system.bookings().confirm(asha.id(), booking.id(), "key-1");
        assertThat(booking.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).doesNotContain("S1-01");
    }

    @Test
    void retriedHoldAndConfirmAreIdempotent() {
        Booking first = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-1");
        Booking retried = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-1");

        assertThat(retried).isSameAs(first);
        assertThat(system.bookings().bookingsOf(asha.id())).hasSize(1);

        assertThat(system.bookings().confirm(asha.id(), first.id(), "key-2"))
                .isSameAs(system.bookings().confirm(asha.id(), first.id(), "key-2"));
        // A duplicate payment webhook arriving under a fresh key is answered, not rejected.
        assertThat(system.bookings().confirm(asha.id(), first.id(), "key-3").status())
                .isEqualTo(BookingStatus.CONFIRMED);
    }

    @RepeatedTest(5)
    void onlyOneOfManyConcurrentRidersGetsTheSameSeat() throws InterruptedException {
        int riders = 64;
        ExecutorService pool = Executors.newFixedThreadPool(riders);
        CountDownLatch startingGun = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(riders);
        AtomicInteger won = new AtomicInteger();
        AtomicInteger lost = new AtomicInteger();

        try {
            for (int rider = 0; rider < riders; rider++) {
                User contender = system.users().register("R" + rider, "r" + rider + "@example.com", UserRole.RIDER);
                pool.submit(() -> {
                    try {
                        startingGun.await();
                        system.bookings().hold(contender.id(), runId, "NDLS", "BPL",
                                List.of("S1-07"), UUID.randomUUID().toString());
                        won.incrementAndGet();
                    } catch (SeatUnavailableException expected) {
                        lost.incrementAndGet();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    finished.countDown();
                });
            }
            startingGun.countDown();
            assertThat(finished.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(won.get()).isEqualTo(1);
        assertThat(lost.get()).isEqualTo(riders - 1);
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).doesNotContain("S1-07");
    }

    @Test
    void concurrentRidersShareOneRunAndOneInventory() throws InterruptedException {
        int riders = 16;
        ExecutorService pool = Executors.newFixedThreadPool(riders);
        CountDownLatch startingGun = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(riders);
        AtomicInteger held = new AtomicInteger();

        try {
            for (int rider = 0; rider < riders; rider++) {
                String seat = train.seatNumbers().get(rider);
                User contender = system.users().register("R" + rider, "r" + rider + "@example.com", UserRole.RIDER);
                pool.submit(() -> {
                    try {
                        startingGun.await();
                        system.bookings().hold(contender.id(), runId, "NDLS", "BPL",
                                List.of(seat), UUID.randomUUID().toString());
                        held.incrementAndGet();
                    } catch (IrctcException | InterruptedException ignored) {
                        // counted by omission
                    }
                    finished.countDown();
                });
            }
            startingGun.countDown();
            assertThat(finished.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        // Every rider asked for a different seat, so every rider gets one - contention is per seat,
        // not per train, and they still share a single run and a single inventory.
        assertThat(held.get()).isEqualTo(riders);
        assertThat(system.admin().materialisedRuns()).hasSize(1);
        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE).get(0).availableSeats())
                .isEqualTo(train.seatCount() - riders);
    }

    @Test
    void multiSeatHoldIsAllOrNothing() {
        system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-03"), "key-1");

        assertThatThrownBy(() -> system.bookings().hold(bhuvan.id(), runId, "NDLS", "BPL",
                List.of("S1-01", "S1-02", "S1-03"), "key-2"))
                .isInstanceOf(SeatUnavailableException.class);

        // The two seats that were briefly claimed are back in the pool.
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).contains("S1-01", "S1-02");
        assertThat(system.bookings().bookingsOf(bhuvan.id())).isEmpty();
    }

    @Test
    void expiredHoldFreesTheSeatWithoutAnySweeperAndCannotBeConfirmed() {
        Booking booking = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S2-01"), "key-1");
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).doesNotContain("S2-01");

        clock.advanceBy(HOLD_TTL.plusMinutes(1));

        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).contains("S2-01");
        assertThat(booking.status()).isEqualTo(BookingStatus.HELD);   // the row is stale, availability is not

        assertThatThrownBy(() -> system.bookings().confirm(asha.id(), booking.id(), "key-2"))
                .isInstanceOf(HoldExpiredException.class);
        assertThat(booking.status()).isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    void sweeperClosesOutLapsedHoldRows() {
        Booking booking = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S2-01"), "key-1");
        assertThat(system.bookings().releaseExpiredHolds()).isZero();

        clock.advanceBy(HOLD_TTL.plusMinutes(1));

        assertThat(system.bookings().releaseExpiredHolds()).isEqualTo(1);
        assertThat(booking.status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(system.bookings().releaseExpiredHolds()).isZero();
    }

    @Test
    void aSeatFreedByExpiryCanBeTakenByAnotherRiderAndTheLateReleaseDoesNotEvictThem() {
        Booking lapsing = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-1");
        clock.advanceBy(HOLD_TTL.plusMinutes(1));

        Booking taker = system.bookings().hold(bhuvan.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-2");
        system.bookings().confirm(bhuvan.id(), taker.id(), "key-3");

        // The sweeper runs late, after the seat already changed hands.
        system.bookings().releaseExpiredHolds();

        assertThat(lapsing.status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(taker.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).doesNotContain("S1-01");
    }

    @Test
    void cancellingOnePassengerLeavesTheRestOfThePartyConfirmed() {
        Booking family = system.bookings().holdAny(asha.id(), runId, "NDLS", "BPL", 3, "key-1");
        system.bookings().confirm(asha.id(), family.id(), "key-2");
        assertThat(family.activeSeats()).hasSize(3);

        String dropped = family.activeSeats().iterator().next();
        system.bookings().cancelSeats(asha.id(), family.id(), List.of(dropped));

        assertThat(family.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(family.activeSeats()).hasSize(2);
        assertThat(system.search().availableSeats(runId, "NDLS", "BPL")).contains(dropped);

        system.bookings().cancel(asha.id(), family.id());
        assertThat(family.status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE).get(0).availableSeats())
                .isEqualTo(train.seatCount());
    }

    @Test
    void cancellingARunKeepsTheAffectedBookingsForFollowUp() {
        Booking booking = system.bookings().hold(asha.id(), runId, "NDLS", "AGC", List.of("S1-05"), "key-1");
        system.bookings().confirm(asha.id(), booking.id(), "key-2");

        RunCancellation cancellation = system.admin().cancelRun(operator.id(), schedule.id(), TRAVEL_DATE);

        assertThat(cancellation.needsFollowUp()).isTrue();
        assertThat(cancellation.affectedBookings()).containsExactly(booking);
        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE)).isEmpty();
        assertThatThrownBy(() -> system.bookings().hold(bhuvan.id(), runId, "NDLS", "BPL",
                List.of("S1-09"), "key-3")).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void rejectsJourneysThisTrainDoesNotServeAndDatesItDoesNotRun() {
        assertThatThrownBy(() -> system.bookings().hold(asha.id(), runId, "BPL", "NDLS", List.of("S1-01"), "key-1"))
                .isInstanceOf(InvalidRequestException.class);

        String outOfSeasonRunId = schedule.id() + "#" + TRAVEL_DATE.plusMonths(6);
        assertThatThrownBy(() -> system.bookings().hold(asha.id(), outOfSeasonRunId, "NDLS", "BPL",
                List.of("S1-01"), "key-2")).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void rejectsBookingATrainThatHasAlreadyDeparted() {
        clock.setTo(TRAVEL_DATE.atTime(17, 30));   // 35 minutes after departure from NDLS

        assertThat(system.search().search("NDLS", "BPL", TRAVEL_DATE)).isEmpty();
        assertThatThrownBy(() -> system.bookings().hold(asha.id(), runId, "NDLS", "BPL",
                List.of("S1-01"), "key-1")).isInstanceOf(InvalidRequestException.class);

        // ... but a rider boarding at a later stop can still book it.
        assertThat(system.search().search("JHS", "BPL", TRAVEL_DATE)).hasSize(1);
        assertThat(system.bookings().hold(asha.id(), runId, "JHS", "BPL", List.of("S1-01"), "key-2").status())
                .isEqualTo(BookingStatus.HELD);
    }

    @Test
    void ridersCannotManageTimetablesOrTouchOtherRidersBookings() {
        assertThatThrownBy(() -> system.admin().createTrain(asha.id(), "99999", "Ghost", 1, 1))
                .isInstanceOf(PermissionDeniedException.class);

        Booking booking = system.bookings().hold(asha.id(), runId, "NDLS", "BPL", List.of("S1-01"), "key-1");
        assertThatThrownBy(() -> system.bookings().cancel(bhuvan.id(), booking.id()))
                .isInstanceOf(PermissionDeniedException.class);
        assertThatThrownBy(() -> system.bookings().confirm(bhuvan.id(), booking.id(), "key-2"))
                .isInstanceOf(PermissionDeniedException.class);
    }

    @Test
    void segmentOverlapPolicyResellsASeatOnANonOverlappingLeg() {
        MutableClock localClock = MutableClock.at(NOW);
        IrctcSystem segmented = new IrctcSystem(localClock, HOLD_TTL, SegmentOverlapOccupancyPolicy.INSTANCE);
        User admin = segmented.users().register("Ops", "ops2@ir.gov.in", UserRole.ADMIN);
        User carol = segmented.users().register("Carol", "carol@example.com", UserRole.RIDER);
        User dev = segmented.users().register("Dev", "dev@example.com", UserRole.RIDER);
        seedStations(segmented, admin);
        Train rake = segmented.admin().createTrain(admin.id(), "12301", "Rajdhani", 1, 4);
        dailySchedule(segmented, admin, rake);

        String id = segmented.search().search("NDLS", "AGC", TRAVEL_DATE).get(0).trainRunId();
        Booking firstLeg = segmented.bookings().hold(carol.id(), id, "NDLS", "AGC", List.of("S1-01"), "key-1");
        segmented.bookings().confirm(carol.id(), firstLeg.id(), "key-1");

        // JHS -> BPL does not overlap NDLS -> AGC, so the same seat sells twice.
        Booking laterLeg = segmented.bookings().hold(dev.id(), id, "JHS", "BPL", List.of("S1-01"), "key-2");
        assertThat(laterLeg.status()).isEqualTo(BookingStatus.HELD);

        // End to end does overlap both, and is refused.
        assertThatThrownBy(() -> segmented.bookings().hold(dev.id(), id, "NDLS", "BPL",
                List.of("S1-01"), "key-3")).isInstanceOf(SeatUnavailableException.class);
        assertThat(segmented.search().availableSeats(id, "AGC", "JHS")).contains("S1-01");
    }
}
