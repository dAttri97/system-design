package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

/**
 * One stop of a schedule's route.
 * <p>
 * Offsets are minutes from the run's start, never timestamps - that is what makes a schedule
 * date-independent and lets one row serve every date the train runs. An overnight train is simply
 * a stop with an offset beyond 1440.
 * <p>
 * The origin has both offsets {@code 0}; a terminus repeats its arrival offset as its departure
 * offset. Modelling them that way avoids nullable columns for what is really "no dwell time".
 */
public record RouteStop(String stationCode, int sequence, int arrivalOffsetMinutes, int departureOffsetMinutes) {

    public RouteStop {
        if (stationCode == null || stationCode.isBlank()) {
            throw new InvalidRequestException("Route stop needs a station code");
        }
        stationCode = stationCode.toUpperCase();
        if (sequence < 0) {
            throw new InvalidRequestException("Stop sequence must be non-negative, got " + sequence);
        }
        if (arrivalOffsetMinutes < 0 || departureOffsetMinutes < arrivalOffsetMinutes) {
            throw new InvalidRequestException("Stop " + stationCode + " has offsets arrival="
                    + arrivalOffsetMinutes + " departure=" + departureOffsetMinutes
                    + "; departure must not precede arrival and neither may be negative");
        }
    }

    /** Convenience for a stop the train passes through without a scheduled halt. */
    public static RouteStop at(String stationCode, int sequence, int offsetMinutes) {
        return new RouteStop(stationCode, sequence, offsetMinutes, offsetMinutes);
    }

    public int dwellMinutes() {
        return departureOffsetMinutes - arrivalOffsetMinutes;
    }
}
