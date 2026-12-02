package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The recurring timetable of one train: where it stops, in what order, and on which days it runs.
 * Deliberately holds no absolute date (PRD data model) - a date turns a schedule into a
 * {@link TrainRun}.
 * <p>
 * Runs are <em>derived</em> from this pattern rather than pre-materialised for every future date,
 * the same way a court's slots are derived from its opening hours: {@link #runsOn(LocalDate)} is a
 * pure function, so the system never has to keep a year of empty rows just to answer a search.
 */
public record Schedule(String id,
                       String trainId,
                       LocalTime startTime,
                       Set<DayOfWeek> daysOfWeek,
                       LocalDate validFrom,
                       LocalDate validTo,
                       List<RouteStop> stops) {

    public Schedule {
        if (trainId == null || trainId.isBlank()) {
            throw new InvalidRequestException("A schedule must belong to a train");
        }
        if (startTime == null) {
            throw new InvalidRequestException("A schedule needs the origin departure time");
        }
        if (daysOfWeek == null || daysOfWeek.isEmpty()) {
            throw new InvalidRequestException("A schedule must run on at least one day of the week");
        }
        if (validFrom == null || validTo == null || validTo.isBefore(validFrom)) {
            throw new InvalidRequestException("Schedule validity must be a non-empty date range, got "
                    + validFrom + " -> " + validTo);
        }
        if (stops == null || stops.size() < 2) {
            throw new InvalidRequestException("A route needs at least an origin and a destination");
        }
        daysOfWeek = EnumSet.copyOf(daysOfWeek);
        stops = List.copyOf(sortedAndValidated(stops));
    }

    private static List<RouteStop> sortedAndValidated(List<RouteStop> stops) {
        List<RouteStop> ordered = new ArrayList<>(stops);
        ordered.sort((left, right) -> Integer.compare(left.sequence(), right.sequence()));

        Set<String> seenStations = new HashSet<>();
        for (int index = 0; index < ordered.size(); index++) {
            RouteStop stop = ordered.get(index);
            if (stop.sequence() != index) {
                throw new InvalidRequestException(
                        "Stop sequences must be 0..n-1 with no gaps or duplicates; found " + stop.sequence()
                                + " at position " + index);
            }
            if (!seenStations.add(stop.stationCode())) {
                throw new InvalidRequestException("Station " + stop.stationCode() + " appears twice on the route");
            }
            if (index == 0 && stop.arrivalOffsetMinutes() != 0) {
                throw new InvalidRequestException("The origin stop must sit at offset 0, got "
                        + stop.arrivalOffsetMinutes());
            }
            if (index > 0 && stop.arrivalOffsetMinutes() < ordered.get(index - 1).departureOffsetMinutes()) {
                throw new InvalidRequestException("Stop " + stop.stationCode()
                        + " arrives before the train has left " + ordered.get(index - 1).stationCode());
            }
        }
        return ordered;
    }

    /** True when a train actually runs on {@code date} - the recurrence rule, in one place. */
    public boolean runsOn(LocalDate date) {
        return date != null
                && !date.isBefore(validFrom)
                && !date.isAfter(validTo)
                && daysOfWeek.contains(date.getDayOfWeek());
    }

    public Optional<RouteStop> stopAt(String stationCode) {
        if (stationCode == null) {
            return Optional.empty();
        }
        String code = stationCode.toUpperCase();
        return stops.stream().filter(stop -> stop.stationCode().equals(code)).findFirst();
    }

    public RouteStop requireStop(String stationCode) {
        return stopAt(stationCode).orElseThrow(() -> new InvalidRequestException(
                "Station " + stationCode + " is not on this route (" + routeDescription() + ")"));
    }

    /**
     * The travelled segment, but only when the route visits {@code from} <em>before</em> {@code to}
     * (PRD FR4). An empty result means "this train does not serve that journey", including the
     * return direction, which is a different schedule.
     */
    public Optional<RouteSegment> segmentBetween(String fromStation, String toStation) {
        Optional<RouteStop> from = stopAt(fromStation);
        Optional<RouteStop> to = stopAt(toStation);
        if (from.isEmpty() || to.isEmpty() || from.get().sequence() >= to.get().sequence()) {
            return Optional.empty();
        }
        return Optional.of(new RouteSegment(from.get().sequence(), to.get().sequence()));
    }

    public RouteSegment requireSegment(String fromStation, String toStation) {
        return segmentBetween(fromStation, toStation).orElseThrow(() -> new InvalidRequestException(
                "This train does not run " + fromStation + " -> " + toStation + " (" + routeDescription() + ")"));
    }

    /** Wall-clock departure from {@code stop} on {@code date}; overnight offsets roll into the next day. */
    public LocalDateTime departureFrom(RouteStop stop, LocalDate date) {
        return runStart(date).plusMinutes(stop.departureOffsetMinutes());
    }

    public LocalDateTime arrivalAt(RouteStop stop, LocalDate date) {
        return runStart(date).plusMinutes(stop.arrivalOffsetMinutes());
    }

    public LocalDateTime runStart(LocalDate date) {
        return date.atTime(startTime);
    }

    public RouteStop origin() {
        return stops.get(0);
    }

    public RouteStop terminus() {
        return stops.get(stops.size() - 1);
    }

    public String routeDescription() {
        return String.join(" -> ", stops.stream().map(RouteStop::stationCode).toList());
    }

    @Override
    public String toString() {
        return routeDescription() + " departing " + startTime + " on " + daysOfWeek;
    }
}
