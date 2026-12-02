package com.attri.systemdesign.lld.irctc.model;

import java.time.LocalDate;
import java.util.Objects;

/**
 * One calendar date's instance of a schedule - what search filters on and what seat inventory
 * hangs off (PRD data model).
 * <p>
 * Cancellation is a guarded transition so that two admins cancelling the same run cannot both
 * "win"; exactly one call to {@link #markCancelled()} returns {@code true}, and only that caller
 * goes on to collect the affected bookings for refund follow-up (FR3).
 */
public final class TrainRun {

    private final RunKey key;
    private final String trainId;

    private RunStatus status = RunStatus.SCHEDULED;

    public TrainRun(RunKey key, String trainId) {
        this.key = Objects.requireNonNull(key, "key");
        this.trainId = Objects.requireNonNull(trainId, "trainId");
    }

    public String id() {
        return key.id();
    }

    public RunKey key() {
        return key;
    }

    public String scheduleId() {
        return key.scheduleId();
    }

    public LocalDate runDate() {
        return key.runDate();
    }

    public String trainId() {
        return trainId;
    }

    public synchronized RunStatus status() {
        return status;
    }

    public synchronized boolean isCancelled() {
        return status == RunStatus.CANCELLED;
    }

    /** @return {@code true} if this call performed the transition, {@code false} if already cancelled */
    public synchronized boolean markCancelled() {
        if (status == RunStatus.CANCELLED) {
            return false;
        }
        status = RunStatus.CANCELLED;
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TrainRun run && key.equals(run.key);
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }

    @Override
    public String toString() {
        return "TrainRun{" + key + ", " + status() + "}";
    }
}
