package com.attri.systemdesign.lld.irctc.util;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * A {@link Clock} that can be moved forwards on demand.
 * <p>
 * Every time-dependent rule here is of the form "N minutes until the hold expires" or "the train
 * has already departed". Exercising those against the wall clock would mean sleeping; this lets
 * the demo and tests state "it is now six minutes later" outright.
 */
public final class MutableClock extends Clock {

    private final ZoneId zone;
    private volatile Instant instant;

    private MutableClock(Instant instant, ZoneId zone) {
        this.instant = instant;
        this.zone = zone;
    }

    public static MutableClock at(LocalDateTime dateTime) {
        ZoneId zone = ZoneId.systemDefault();
        return new MutableClock(dateTime.atZone(zone).toInstant(), zone);
    }

    public void advanceBy(Duration amount) {
        instant = instant.plus(amount);
    }

    public void setTo(LocalDateTime dateTime) {
        instant = dateTime.atZone(zone).toInstant();
    }

    public LocalDateTime currentDateTime() {
        return LocalDateTime.ofInstant(instant, zone);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId newZone) {
        return new MutableClock(instant, newZone);
    }

    @Override
    public Instant instant() {
        return instant;
    }
}
