package com.attri.systemdesign.lld.irctc;

import com.attri.systemdesign.lld.irctc.policy.SeatOccupancyPolicy;
import com.attri.systemdesign.lld.irctc.policy.WholeRunOccupancyPolicy;
import com.attri.systemdesign.lld.irctc.repository.BookingRepository;
import com.attri.systemdesign.lld.irctc.repository.ScheduleRepository;
import com.attri.systemdesign.lld.irctc.repository.SeatInventoryRegistry;
import com.attri.systemdesign.lld.irctc.repository.StationRepository;
import com.attri.systemdesign.lld.irctc.repository.TrainRepository;
import com.attri.systemdesign.lld.irctc.repository.TrainRunRepository;
import com.attri.systemdesign.lld.irctc.repository.UserRepository;
import com.attri.systemdesign.lld.irctc.repository.inmemory.InMemoryBookingRepository;
import com.attri.systemdesign.lld.irctc.repository.inmemory.InMemoryScheduleRepository;
import com.attri.systemdesign.lld.irctc.repository.inmemory.InMemoryStationRepository;
import com.attri.systemdesign.lld.irctc.repository.inmemory.InMemoryTrainRepository;
import com.attri.systemdesign.lld.irctc.repository.inmemory.InMemoryTrainRunRepository;
import com.attri.systemdesign.lld.irctc.repository.inmemory.InMemoryUserRepository;
import com.attri.systemdesign.lld.irctc.service.AdminService;
import com.attri.systemdesign.lld.irctc.service.BookingService;
import com.attri.systemdesign.lld.irctc.service.SearchService;
import com.attri.systemdesign.lld.irctc.service.UserService;
import com.attri.systemdesign.lld.irctc.util.IdempotencyStore;

import java.time.Clock;
import java.time.Duration;

/**
 * Composition root: wires the in-memory repositories into the four services.
 * <p>
 * Nothing below this class knows how the object graph is built, so swapping the in-memory
 * repositories for JPA ones - or handing the whole thing to a DI container - is a change confined
 * to this file. The three constructor knobs are the ones an operator would actually want to turn:
 * the {@link Clock} (so time-based rules are testable), the hold TTL, and the
 * {@link SeatOccupancyPolicy} that decides whether a seat is sold per run or per leg.
 */
public final class IrctcSystem {

    private static final Duration DEFAULT_HOLD_TTL = Duration.ofMinutes(10);

    private final UserService userService;
    private final AdminService adminService;
    private final SearchService searchService;
    private final BookingService bookingService;

    public IrctcSystem() {
        this(Clock.systemDefaultZone(), DEFAULT_HOLD_TTL, WholeRunOccupancyPolicy.INSTANCE);
    }

    public IrctcSystem(Clock clock) {
        this(clock, DEFAULT_HOLD_TTL, WholeRunOccupancyPolicy.INSTANCE);
    }

    public IrctcSystem(Clock clock, Duration holdTtl, SeatOccupancyPolicy occupancyPolicy) {
        UserRepository userRepository = new InMemoryUserRepository();
        StationRepository stationRepository = new InMemoryStationRepository();
        TrainRepository trainRepository = new InMemoryTrainRepository();
        ScheduleRepository scheduleRepository = new InMemoryScheduleRepository();
        TrainRunRepository trainRunRepository = new InMemoryTrainRunRepository();
        BookingRepository bookingRepository = new InMemoryBookingRepository();
        SeatInventoryRegistry inventories = new SeatInventoryRegistry(
                occupancyPolicy == null ? WholeRunOccupancyPolicy.INSTANCE : occupancyPolicy);
        IdempotencyStore idempotency = new IdempotencyStore();

        this.userService = new UserService(userRepository);
        this.adminService = new AdminService(stationRepository, trainRepository, scheduleRepository,
                trainRunRepository, bookingRepository, userService, clock);
        this.searchService = new SearchService(scheduleRepository, trainRunRepository, inventories,
                adminService, clock);
        this.bookingService = new BookingService(bookingRepository, trainRunRepository, inventories,
                adminService, userService, idempotency, clock, holdTtl);
    }

    public UserService users() {
        return userService;
    }

    public AdminService admin() {
        return adminService;
    }

    public SearchService search() {
        return searchService;
    }

    public BookingService bookings() {
        return bookingService;
    }
}
