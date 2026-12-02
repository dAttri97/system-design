package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

/**
 * The half-open stop range {@code [fromSequence, toSequence)} a rider actually travels.
 * <p>
 * Half-open is the same trick a time range uses: a rider alighting at stop 4 and one boarding at
 * stop 4 do not conflict, so the whole "can these two share a seat?" question reduces to
 * {@link #overlaps(RouteSegment)}. Sequences, not station codes, because sequence comparison is
 * what makes a sub-route of a longer run a first-class search result (PRD FR4).
 */
public record RouteSegment(int fromSequence, int toSequence) {

    public RouteSegment {
        if (fromSequence < 0 || toSequence <= fromSequence) {
            throw new InvalidRequestException(
                    "A segment must run forwards along the route, got " + fromSequence + " -> " + toSequence);
        }
    }

    public boolean overlaps(RouteSegment other) {
        return fromSequence < other.toSequence && other.fromSequence < toSequence;
    }

    public int stopCount() {
        return toSequence - fromSequence;
    }

    @Override
    public String toString() {
        return "stops " + fromSequence + "->" + toSequence;
    }
}
