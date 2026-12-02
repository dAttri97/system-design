package com.attri.systemdesign.lld.irctc.service;

import com.attri.systemdesign.lld.irctc.model.Booking;
import com.attri.systemdesign.lld.irctc.model.TrainRun;

import java.util.List;

/**
 * The outcome of cancelling a run (FR3).
 * <p>
 * The affected bookings are handed back rather than silently dropped: refund and rebook are a
 * policy decision the PRD leaves open, and the one thing that must not happen is a rider's
 * confirmed seat disappearing without anybody holding the list.
 */
public record RunCancellation(TrainRun run, List<Booking> affectedBookings) {

    public RunCancellation {
        affectedBookings = List.copyOf(affectedBookings);
    }

    public boolean needsFollowUp() {
        return !affectedBookings.isEmpty();
    }

    @Override
    public String toString() {
        return "Run " + run.id() + " cancelled; " + affectedBookings.size() + " booking(s) need follow-up";
    }
}
