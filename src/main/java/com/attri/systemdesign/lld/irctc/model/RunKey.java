package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

import java.time.LocalDate;

/**
 * The identity of a run: schedule plus calendar date, rendered as a deterministic id.
 * <p>
 * Making the id derivable rather than a surrogate is what lets <em>search stay read-only</em>.
 * Search can name the run "12301-SCH#2026-09-25" and report its availability without inserting a
 * row; only the booking path materialises the run and its seat inventory. That matches the PRD's
 * NFR - search may be served from a replica, the write path must hit the source of truth.
 */
public record RunKey(String scheduleId, LocalDate runDate) {

    private static final String SEPARATOR = "#";

    public RunKey {
        if (scheduleId == null || scheduleId.isBlank() || scheduleId.contains(SEPARATOR)) {
            throw new InvalidRequestException("Schedule id must be present and free of '" + SEPARATOR + "'");
        }
        if (runDate == null) {
            throw new InvalidRequestException("A run needs a date");
        }
    }

    public String id() {
        return scheduleId + SEPARATOR + runDate;
    }

    public static RunKey parse(String runId) {
        int separator = runId == null ? -1 : runId.lastIndexOf(SEPARATOR);
        if (separator <= 0) {
            throw new InvalidRequestException("Malformed train run id: " + runId);
        }
        try {
            return new RunKey(runId.substring(0, separator), LocalDate.parse(runId.substring(separator + 1)));
        } catch (java.time.format.DateTimeParseException cause) {
            throw new InvalidRequestException("Malformed train run id: " + runId);
        }
    }

    @Override
    public String toString() {
        return id();
    }
}
