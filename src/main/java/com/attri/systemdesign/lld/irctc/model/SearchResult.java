package com.attri.systemdesign.lld.irctc.model;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * One matching run for a searched journey, denormalised with everything a results page renders -
 * train, the two stops, the times for <em>this</em> segment and the live seat count - so the caller
 * never issues a second lookup.
 * <p>
 * {@code availableSeats} is a snapshot. It may be stale by the time the rider acts on it, which is
 * precisely why the booking path re-checks atomically instead of trusting a search result.
 */
public record SearchResult(String trainRunId,
                           String trainId,
                           String trainNumber,
                           String trainName,
                           LocalDate runDate,
                           String fromStation,
                           String toStation,
                           RouteSegment segment,
                           LocalDateTime departure,
                           LocalDateTime arrival,
                           int availableSeats) {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd MMM HH:mm");

    public Duration journeyDuration() {
        return Duration.between(departure, arrival);
    }

    @Override
    public String toString() {
        return "%s %s | %s %s -> %s %s | %dh%02dm | %d seats free".formatted(
                trainNumber, trainName,
                fromStation, STAMP.format(departure),
                toStation, STAMP.format(arrival),
                journeyDuration().toHours(), journeyDuration().toMinutesPart(),
                availableSeats);
    }
}
