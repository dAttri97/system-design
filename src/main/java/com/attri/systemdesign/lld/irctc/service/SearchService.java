package com.attri.systemdesign.lld.irctc.service;

import com.attri.systemdesign.lld.irctc.model.RouteSegment;
import com.attri.systemdesign.lld.irctc.model.RouteStop;
import com.attri.systemdesign.lld.irctc.model.RunKey;
import com.attri.systemdesign.lld.irctc.model.Schedule;
import com.attri.systemdesign.lld.irctc.model.SearchResult;
import com.attri.systemdesign.lld.irctc.model.Train;
import com.attri.systemdesign.lld.irctc.model.TrainRun;
import com.attri.systemdesign.lld.irctc.repository.ScheduleRepository;
import com.attri.systemdesign.lld.irctc.repository.SeatInventoryRegistry;
import com.attri.systemdesign.lld.irctc.repository.TrainRunRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A -> B on a date, sub-routes included (FR4, FR5).
 *
 * <h2>Read-only, on purpose</h2>
 * Search never materialises a run or a seat inventory. A date nobody has booked yet has no rows at
 * all, and its availability is simply the train's capacity; the run id it reports is derivable
 * ({@link RunKey}), so the rider can act on a result that has no row behind it yet. That is what
 * makes this path safe to serve from a replica or a cache, per the PRD's NFR, while the write path
 * stays on the source of truth.
 *
 * <h2>Sub-routes fall out of sequence comparison</h2>
 * A train NDLS -> AGC -> JHS -> BPL matches a search for AGC -> BPL because {@code seq(AGC) <
 * seq(BPL)} on the same schedule. Nothing special-cases "intermediate stop", and the reverse
 * direction correctly does not match - that is a different schedule.
 */
public final class SearchService {

    private final ScheduleRepository scheduleRepository;
    private final TrainRunRepository trainRunRepository;
    private final SeatInventoryRegistry inventories;
    private final AdminService catalogue;
    private final Clock clock;

    public SearchService(ScheduleRepository scheduleRepository, TrainRunRepository trainRunRepository,
                         SeatInventoryRegistry inventories, AdminService catalogue, Clock clock) {
        this.scheduleRepository = scheduleRepository;
        this.trainRunRepository = trainRunRepository;
        this.inventories = inventories;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    /** Matching runs with live availability for the searched segment, earliest departure first. */
    public List<SearchResult> search(String fromStation, String toStation, LocalDate date) {
        String from = catalogue.requireStation(fromStation).code();
        String to = catalogue.requireStation(toStation).code();
        LocalDateTime now = LocalDateTime.now(clock);

        List<SearchResult> results = new ArrayList<>();
        // Start from the origin index rather than the whole timetable.
        for (Schedule schedule : scheduleRepository.findServing(from)) {
            if (!schedule.runsOn(date)) {
                continue;
            }
            Optional<RouteSegment> segment = schedule.segmentBetween(from, to);
            if (segment.isEmpty()) {
                continue;
            }
            toResult(schedule, segment.get(), date, now).ifPresent(results::add);
        }

        results.sort(Comparator.comparing(SearchResult::departure).thenComparing(SearchResult::trainNumber));
        return results;
    }

    /** The seat map for one run and segment - what a rider sees when picking a seat. */
    public List<String> availableSeats(String trainRunId, String fromStation, String toStation) {
        RunKey key = RunKey.parse(trainRunId);
        Schedule schedule = catalogue.requireSchedule(key.scheduleId());
        RouteSegment segment = schedule.requireSegment(fromStation, toStation);
        Train train = catalogue.requireTrain(schedule.trainId());
        return inventories.peek(key.id())
                .map(inventory -> inventory.availableSeats(segment, LocalDateTime.now(clock)))
                .orElse(train.seatNumbers());
    }

    private Optional<SearchResult> toResult(Schedule schedule, RouteSegment segment, LocalDate date,
                                            LocalDateTime now) {
        RouteStop fromStop = schedule.stops().get(segment.fromSequence());
        RouteStop toStop = schedule.stops().get(segment.toSequence());

        LocalDateTime departure = schedule.departureFrom(fromStop, date);
        if (!departure.isAfter(now)) {
            return Optional.empty();   // the train has already left this station today
        }

        RunKey key = new RunKey(schedule.id(), date);
        Optional<TrainRun> run = trainRunRepository.find(key);
        if (run.isPresent() && run.get().isCancelled()) {
            return Optional.empty();
        }

        Train train = catalogue.requireTrain(schedule.trainId());
        int available = inventories.peek(key.id())
                .map(inventory -> inventory.availableSeatCount(segment, now))
                .orElseGet(train::seatCount);   // nothing held on this date yet

        return Optional.of(new SearchResult(key.id(), train.id(), train.number(), train.name(), date,
                fromStop.stationCode(), toStop.stationCode(), segment,
                departure, schedule.arrivalAt(toStop, date), available));
    }
}
