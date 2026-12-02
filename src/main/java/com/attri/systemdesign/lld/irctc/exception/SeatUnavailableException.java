package com.attri.systemdesign.lld.irctc.exception;

import java.util.List;

/**
 * Raised when the optimistic seat claim lost the race, i.e. the double-booking guard rejected
 * the hold. Carries the seats that could not be claimed so the caller can re-render availability
 * instead of guessing which one went.
 */
public class SeatUnavailableException extends IrctcException {

    private final List<String> unavailableSeats;

    public SeatUnavailableException(String message, List<String> unavailableSeats) {
        super(message);
        this.unavailableSeats = List.copyOf(unavailableSeats);
    }

    public List<String> unavailableSeats() {
        return unavailableSeats;
    }
}
