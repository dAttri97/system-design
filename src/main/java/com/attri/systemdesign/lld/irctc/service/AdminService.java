package com.attri.systemdesign.lld.irctc.service;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;
import com.attri.systemdesign.lld.irctc.exception.ResourceNotFoundException;
import com.attri.systemdesign.lld.irctc.model.Booking;
import com.attri.systemdesign.lld.irctc.model.BookingStatus;
import com.attri.systemdesign.lld.irctc.model.RouteStop;
import com.attri.systemdesign.lld.irctc.model.RunKey;
import com.attri.systemdesign.lld.irctc.model.Schedule;
import com.attri.systemdesign.lld.irctc.model.Station;
import com.attri.systemdesign.lld.irctc.model.Train;
import com.attri.systemdesign.lld.irctc.model.TrainRun;
import com.attri.systemdesign.lld.irctc.repository.BookingRepository;
import com.attri.systemdesign.lld.irctc.repository.ScheduleRepository;
import com.attri.systemdesign.lld.irctc.repository.StationRepository;
import com.attri.systemdesign.lld.irctc.repository.TrainRepository;
import com.attri.systemdesign.lld.irctc.repository.TrainRunRepository;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Defining what exists to be booked (FR1-FR3), and the catalogue lookups the read and write paths
 * both need.
 * <p>
 * Trains, schedules and stations are written rarely and read constantly, which is why they are
 * immutable values here: an amended schedule is a new row, so a run that has already sold seats
 * keeps the timetable it was sold under.
 */
public final class AdminService {

    private final StationRepository stationRepository;
    private final TrainRepository trainRepository;
    private final ScheduleRepository scheduleRepository;
    private final TrainRunRepository trainRunRepository;
    private final BookingRepository bookingRepository;
    private final UserService userService;
    private final Clock clock;

    public AdminService(StationRepository stationRepository, TrainRepository trainRepository,
                        ScheduleRepository scheduleRepository, TrainRunRepository trainRunRepository,
                        BookingRepository bookingRepository, UserService userService, Clock clock) {
        this.stationRepository = stationRepository;
        this.trainRepository = trainRepository;
        this.scheduleRepository = scheduleRepository;
        this.trainRunRepository = trainRunRepository;
        this.bookingRepository = bookingRepository;
        this.userService = userService;
        this.clock = clock;
    }

    public Station registerStation(String adminId, String code, String name, String city) {
        userService.requireAdmin(adminId);
        return stationRepository.save(new Station(code, name, city));
    }

    /** FR1: create a train and its physical layout. */
    public Train createTrain(String adminId, String number, String name, int coaches, int seatsPerCoach) {
        userService.requireAdmin(adminId);
        Train train = Train.withCoaches(UUID.randomUUID().toString(), number, name, coaches, seatsPerCoach);
        return trainRepository.save(train);
    }

    /**
     * FR2: define the recurring timetable - ordered stops with offsets, plus the days it runs.
     * <p>
     * Stations are validated here rather than inside {@link Schedule} so the model stays free of
     * repository lookups; the schedule itself only enforces what is intrinsic to a route (ordering,
     * offsets that move forwards, no station twice).
     */
    public Schedule defineSchedule(String adminId, String trainId, LocalTime startTime,
                                   Set<DayOfWeek> daysOfWeek, LocalDate validFrom, LocalDate validTo,
                                   List<RouteStop> stops) {
        userService.requireAdmin(adminId);
        requireTrain(trainId);
        stops.forEach(stop -> requireStation(stop.stationCode()));
        Schedule schedule = new Schedule(UUID.randomUUID().toString(), trainId, startTime, daysOfWeek,
                validFrom, validTo, stops);
        return scheduleRepository.save(schedule);
    }

    /**
     * FR3: cancel one date's run.
     * <p>
     * The run row is materialised if it does not exist yet - a cancellation is exactly the case
     * where the absence of a row must not be read as "nothing to cancel", because search would
     * otherwise keep offering the date. Seats are deliberately <em>not</em> released: the bookings
     * stay attached to the cancelled run and come back in {@link RunCancellation} for refund or
     * rebooking, instead of quietly vanishing from the rider's history.
     */
    public RunCancellation cancelRun(String adminId, String scheduleId, LocalDate date) {
        userService.requireAdmin(adminId);
        Schedule schedule = requireSchedule(scheduleId);
        if (!schedule.runsOn(date)) {
            throw new InvalidRequestException("Train " + requireTrain(schedule.trainId()).number()
                    + " does not run on " + date + " (" + schedule.daysOfWeek() + ")");
        }
        if (date.isBefore(LocalDate.now(clock))) {
            throw new InvalidRequestException("Cannot cancel " + date + ", it is in the past");
        }

        TrainRun run = trainRunRepository.findOrCreate(new RunKey(scheduleId, date), schedule.trainId());
        run.markCancelled();

        List<Booking> affected = bookingRepository.findByTrainRunId(run.id()).stream()
                .filter(booking -> booking.status() == BookingStatus.CONFIRMED
                        || booking.status() == BookingStatus.HELD)
                .toList();
        return new RunCancellation(run, affected);
    }

    public Station requireStation(String code) {
        return stationRepository.findByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Station", code));
    }

    public Train requireTrain(String trainId) {
        return trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train", trainId));
    }

    /**
     * Because the engine is scalar-only, each neuron is literally many individual Value multiplies and adds.
     * The README says so directly: the DAG only operates over scalar values, so each neuron is chopped up into
     * its individual tiny adds and multiplies. It’s slow, but nothing is hidden
     * @param scheduleId
     * @return
     */
    public Schedule requireSchedule(String scheduleId) {
        return scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule", scheduleId));
    }

    /** Runs already materialised, for operational views; a date absent here simply has no bookings. */
    public List<TrainRun> materialisedRuns() {
        return trainRunRepository.findAll();
    }

    LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
