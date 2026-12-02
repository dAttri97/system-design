package com.attri.systemdesign.lld.irctc;

import com.attri.systemdesign.lld.irctc.exception.IrctcException;
import com.attri.systemdesign.lld.irctc.model.Booking;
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
import java.util.concurrent.atomic.AtomicReference;

/**
 * A scripted walk through every requirement in {@code IRCTC_PRD.md}, printed to stdout.
 * <p>
 * Runs on a {@link MutableClock} anchored to a fixed instant, so the output is identical on every
 * run and the TTL rules can be exercised without sleeping.
 */
public final class IrctcSystemDemo {

    private static final LocalDate TRAVEL_DATE = LocalDate.of(2026, 9, 25);
    private static final LocalDateTime BOOKING_OPENS = LocalDate.of(2026, 9, 24).atTime(9, 0);
    private static final Duration HOLD_TTL = Duration.ofMinutes(10);

    private final MutableClock clock = MutableClock.at(BOOKING_OPENS);
    private final IrctcSystem system = new IrctcSystem(clock, HOLD_TTL, WholeRunOccupancyPolicy.INSTANCE);

    public static void main(String[] args) {
        new IrctcSystemDemo().run();
    }

    private IrctcSystemDemo() {
    }

    private void run() {
        User operator = system.users().register("Railway Ops", "ops@ir.gov.in", UserRole.ADMIN);
        User asha = system.users().register("Asha", "asha@example.com", UserRole.RIDER);
        User bhuvan = system.users().register("Bhuvan", "bhuvan@example.com", UserRole.RIDER);

        heading("FR1-FR2. Operator defines stations, trains and recurring schedules");
        for (String[] station : new String[][]{
                {"NDLS", "New Delhi", "Delhi"},
                {"AGC", "Agra Cantt", "Agra"},
                {"JHS", "Jhansi Junction", "Jhansi"},
                {"BPL", "Bhopal Junction", "Bhopal"},
                {"MAS", "Chennai Central", "Chennai"}}) {
            system.admin().registerStation(operator.id(), station[0], station[1], station[2]);
        }

        Train rajdhani = system.admin().createTrain(operator.id(), "12301", "Howrah Rajdhani", 2, 12);
        Train duronto = system.admin().createTrain(operator.id(), "12213", "Yesvantpur Duronto", 1, 8);

        Schedule rajdhaniDaily = system.admin().defineSchedule(operator.id(), rajdhani.id(),
                LocalTime.of(16, 55), EnumSet.allOf(DayOfWeek.class),
                TRAVEL_DATE.minusMonths(1), TRAVEL_DATE.plusMonths(3),
                List.of(new RouteStop("NDLS", 0, 0, 0),
                        new RouteStop("AGC", 1, 115, 120),
                        new RouteStop("JHS", 2, 285, 290),
                        new RouteStop("BPL", 3, 540, 540)));

        // Runs on a different weekday than the travel date, purely to show the recurrence filter bite.
        DayOfWeek otherDay = TRAVEL_DATE.getDayOfWeek().plus(1);
        Schedule durontoWeekly = system.admin().defineSchedule(operator.id(), duronto.id(),
                LocalTime.of(6, 30), Set.of(otherDay),
                TRAVEL_DATE.minusMonths(1), TRAVEL_DATE.plusMonths(3),
                List.of(new RouteStop("NDLS", 0, 0, 0),
                        new RouteStop("BPL", 1, 480, 485),
                        new RouteStop("MAS", 2, 1500, 1500)));

        System.out.println("  " + rajdhani + ": " + rajdhaniDaily + ", " + rajdhani.seatCount() + " seats");
        System.out.println("  " + duronto + ": " + durontoWeekly + ", " + duronto.seatCount() + " seats");
        System.out.println("  Today is " + clock.currentDateTime().toLocalDate()
                + "; travelling " + TRAVEL_DATE + " (a " + TRAVEL_DATE.getDayOfWeek() + ")");

        heading("FR4-FR5. Search NDLS -> BPL on " + TRAVEL_DATE);
        List<SearchResult> endToEnd = system.search().search("NDLS", "BPL", TRAVEL_DATE);
        print(endToEnd);
        System.out.println("  " + duronto.number() + " is filtered out: it only runs on " + otherDay + ".");

        heading("FR4. The same run also serves the sub-route AGC -> BPL");
        print(system.search().search("AGC", "BPL", TRAVEL_DATE));
        System.out.println("  BPL -> AGC returns " + system.search().search("BPL", "AGC", TRAVEL_DATE).size()
                + " results: sequence comparison rejects the reverse direction.");

        String runId = runIdOf(endToEnd, "12301");

        heading("FR6-FR7. Asha holds two seats, pays, and confirms");
        Booking ashaBooking = system.bookings().hold(asha.id(), runId, "NDLS", "BPL",
                List.of("S1-01", "S1-02"), "asha-hold-1");
        System.out.println("  held  " + describe(ashaBooking) + ", expires " + ashaBooking.holdExpiresAt());
        List<String> free = freeSeats(runId, "NDLS", "BPL");
        System.out.println("  seats free now: " + free.size() + " of " + rajdhani.seatCount()
                + " -> " + free.subList(0, 6) + " ...");

        Booking retriedHold = system.bookings().hold(asha.id(), runId, "NDLS", "BPL",
                List.of("S1-01", "S1-02"), "asha-hold-1");
        System.out.println("  retry with the same idempotency key returned the same booking: "
                + retriedHold.id().equals(ashaBooking.id()));

        system.bookings().confirm(asha.id(), ashaBooking.id(), "asha-confirm-1");
        System.out.println("  " + describe(ashaBooking));

        heading("Concurrency. 32 riders race for the one remaining window seat S1-07");
        Booking winner = raceForOneSeat(runId);
        system.bookings().confirm(winner.userId(), winner.id(), "winner-confirm");

        heading("FR8. A hold that is never confirmed lapses on its own");
        Booking lapsing = system.bookings().hold(bhuvan.id(), runId, "NDLS", "BPL",
                List.of("S2-01"), "bhuvan-hold-1");
        System.out.println("  held " + describe(lapsing) + " until " + lapsing.holdExpiresAt());
        System.out.println("  S2-01 free? " + freeSeats(runId, "NDLS", "BPL").contains("S2-01"));

        clock.advanceBy(HOLD_TTL.plusMinutes(1));
        System.out.println("  ... " + HOLD_TTL.plusMinutes(1).toMinutes() + " minutes pass, nothing runs ...");
        System.out.println("  S2-01 free? " + freeSeats(runId, "NDLS", "BPL").contains("S2-01")
                + "  (availability never waited for a sweeper)");
        System.out.println("  booking row still says " + lapsing.status() + "; the sweeper closed out "
                + system.bookings().releaseExpiredHolds() + " lapsed hold(s) -> " + lapsing.status());

        Booking tooLate = system.bookings().hold(bhuvan.id(), runId, "NDLS", "BPL",
                List.of("S2-02"), "bhuvan-hold-2");
        clock.advanceBy(HOLD_TTL.plusMinutes(1));
        expectFailure("confirm after the TTL",
                () -> system.bookings().confirm(bhuvan.id(), tooLate.id(), "bhuvan-confirm-2"));

        heading("FR9. Bhuvan books three seats, then cancels one passenger");
        Booking family = system.bookings().holdAny(bhuvan.id(), runId, "NDLS", "BPL", 3, "bhuvan-hold-3");
        system.bookings().confirm(bhuvan.id(), family.id(), "bhuvan-confirm-3");
        System.out.println("  " + describe(family));
        system.bookings().cancelSeats(bhuvan.id(), family.id(), List.of(family.activeSeats().iterator().next()));
        System.out.println("  after cancelling one seat: " + describe(family)
                + ", released " + family.cancelledSeats());
        system.bookings().cancel(bhuvan.id(), family.id());
        System.out.println("  after cancelling the rest: " + describe(family));

        heading("FR3. The operator cancels the next day's run");
        LocalDate disruptedDate = TRAVEL_DATE.plusDays(1);
        String disruptedRunId = runIdOf(system.search().search("NDLS", "BPL", disruptedDate), "12301");
        Booking stranded = system.bookings().hold(asha.id(), disruptedRunId, "NDLS", "AGC",
                List.of("S1-05"), "asha-hold-2");
        system.bookings().confirm(asha.id(), stranded.id(), "asha-confirm-2");

        RunCancellation cancellation = system.admin().cancelRun(operator.id(), rajdhaniDaily.id(), disruptedDate);
        System.out.println("  " + cancellation);
        cancellation.affectedBookings().forEach(booking -> System.out.println("    refund owed: " + describe(booking)));
        System.out.println("  search on " + disruptedDate + " now returns "
                + system.search().search("NDLS", "BPL", disruptedDate).size() + " results");
        expectFailure("booking a cancelled run",
                () -> system.bookings().hold(bhuvan.id(), disruptedRunId, "NDLS", "BPL",
                        List.of("S1-09"), "bhuvan-hold-4"));

        heading("Rejections the platform owes a clear answer to");
        expectFailure("a rider defining a schedule",
                () -> system.admin().createTrain(asha.id(), "99999", "Ghost Express", 1, 1));
        expectFailure("a journey this train does not serve",
                () -> system.bookings().hold(asha.id(), runId, "NDLS", "MAS", List.of("S1-10"), "asha-hold-3"));
        expectFailure("a seat someone else already booked",
                () -> system.bookings().hold(bhuvan.id(), runId, "NDLS", "BPL", List.of("S1-01"), "bhuvan-hold-5"));
        expectFailure("cancelling another rider's booking",
                () -> system.bookings().cancel(bhuvan.id(), ashaBooking.id()));

        heading("Asha's bookings");
        system.bookings().bookingsOf(asha.id()).forEach(booking -> System.out.println("  " + describe(booking)));

        segmentResaleShowcase();
    }

    /**
     * Out of V1 scope, shown because the seam is the point: the same services with a different
     * {@code SeatOccupancyPolicy} sell one seat twice on non-overlapping legs.
     */
    private void segmentResaleShowcase() {
        heading("Out of V1 scope: the same code with segment-overlap occupancy");
        MutableClock localClock = MutableClock.at(BOOKING_OPENS);
        IrctcSystem segmented = new IrctcSystem(localClock, HOLD_TTL, SegmentOverlapOccupancyPolicy.INSTANCE);

        User operator = segmented.users().register("Ops", "ops2@ir.gov.in", UserRole.ADMIN);
        User carol = segmented.users().register("Carol", "carol@example.com", UserRole.RIDER);
        User dev = segmented.users().register("Dev", "dev@example.com", UserRole.RIDER);
        for (String[] station : new String[][]{{"NDLS", "New Delhi", "Delhi"}, {"AGC", "Agra Cantt", "Agra"},
                {"BPL", "Bhopal Junction", "Bhopal"}}) {
            segmented.admin().registerStation(operator.id(), station[0], station[1], station[2]);
        }
        Train train = segmented.admin().createTrain(operator.id(), "12301", "Howrah Rajdhani", 1, 4);
        Schedule schedule = segmented.admin().defineSchedule(operator.id(), train.id(), LocalTime.of(16, 55),
                EnumSet.allOf(DayOfWeek.class), TRAVEL_DATE.minusMonths(1), TRAVEL_DATE.plusMonths(1),
                List.of(new RouteStop("NDLS", 0, 0, 0),
                        new RouteStop("AGC", 1, 115, 120),
                        new RouteStop("BPL", 2, 540, 540)));

        String runId = segmented.search().search("NDLS", "AGC", TRAVEL_DATE).get(0).trainRunId();
        Booking legOne = segmented.bookings().hold(carol.id(), runId, "NDLS", "AGC", List.of("S1-01"), "carol-1");
        segmented.bookings().confirm(carol.id(), legOne.id(), "carol-1");
        System.out.println("  Carol books S1-01 for NDLS -> AGC");

        Booking legTwo = segmented.bookings().hold(dev.id(), runId, "AGC", "BPL", List.of("S1-01"), "dev-1");
        segmented.bookings().confirm(dev.id(), legTwo.id(), "dev-1");
        System.out.println("  Dev books the same seat for AGC -> BPL: " + describe(legTwo));
        expectFailure("a third rider wanting S1-01 end to end",
                () -> segmented.bookings().hold(carol.id(), runId, "NDLS", "BPL", List.of("S1-01"), "carol-2"));
        System.out.println("  schedule " + schedule.routeDescription()
                + " - unchanged services, one policy swapped in the composition root");
    }

    private Booking raceForOneSeat(String runId) {
        int riders = 32;
        ExecutorService pool = Executors.newFixedThreadPool(riders);
        CountDownLatch startingGun = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(riders);
        AtomicReference<Booking> winner = new AtomicReference<>();
        AtomicInteger won = new AtomicInteger();
        AtomicInteger lost = new AtomicInteger();

        try {
            for (int rider = 0; rider < riders; rider++) {
                User contender = system.users().register("Rider " + rider, "rider" + rider + "@example.com",
                        UserRole.RIDER);
                pool.submit(() -> {
                    try {
                        startingGun.await();
                        winner.set(system.bookings().hold(contender.id(), runId, "NDLS", "BPL",
                                List.of("S1-07"), UUID.randomUUID().toString()));
                        won.incrementAndGet();
                    } catch (IrctcException rejected) {
                        lost.incrementAndGet();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } finally {
                        finished.countDown();
                    }
                });
            }
            startingGun.countDown();
            if (!finished.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("riders did not finish in time");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdownNow();
        }

        System.out.println("  " + won.get() + " hold succeeded, " + lost.get() + " were told the seat was gone");
        System.out.println("  S1-07 free? " + freeSeats(runId, "NDLS", "BPL").contains("S1-07"));
        System.out.println("  (exactly one winner is the whole double-booking guarantee; "
                + "the losers see refreshed availability, not an error page)");
        return winner.get();
    }

    private static String runIdOf(List<SearchResult> results, String trainNumber) {
        return results.stream()
                .filter(result -> result.trainNumber().equals(trainNumber))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no run found for train " + trainNumber))
                .trainRunId();
    }

    private List<String> freeSeats(String runId, String from, String to) {
        return system.search().availableSeats(runId, from, to);
    }

    private static void print(List<SearchResult> results) {
        if (results.isEmpty()) {
            System.out.println("  (no trains)");
        }
        results.forEach(result -> System.out.println("  " + result));
    }

    private static String describe(Booking booking) {
        return "booking " + booking.id().substring(0, 8) + " " + booking.fromStation() + "->"
                + booking.toStation() + " seats=" + booking.activeSeats() + " " + booking.status();
    }

    private static void expectFailure(String what, Runnable action) {
        try {
            action.run();
            System.out.println("  " + what + ": UNEXPECTEDLY ALLOWED");
        } catch (IrctcException rejected) {
            System.out.println("  " + what + " -> " + rejected.getClass().getSimpleName()
                    + ": " + rejected.getMessage());
        }
    }

    private static void heading(String title) {
        System.out.println();
        System.out.println("== " + title + " ==");
    }
}
