package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

import java.util.ArrayList;
import java.util.List;

/**
 * The reusable template - "12301 Rajdhani Express" - and its physical seat layout.
 * <p>
 * The layout lives here rather than on the run because coaches are a property of the rake, not of
 * a calendar date. {@link com.attri.systemdesign.lld.irctc.repository.SeatInventory} materialises
 * one mutable seat per number per run from this list, so the same template can back a thousand
 * runs without a thousand copies of the layout.
 * <p>
 * V1 is single-class (PRD scope): one flat list of seat numbers, no berth types.
 */
public record Train(String id, String number, String name, List<String> seatNumbers) {

    public Train {
        if (number == null || number.isBlank()) {
            throw new InvalidRequestException("Train number is required");
        }
        if (seatNumbers == null || seatNumbers.isEmpty()) {
            throw new InvalidRequestException("Train " + number + " must have at least one seat");
        }
        seatNumbers = List.copyOf(seatNumbers);
    }

    /** Builds a layout of {@code coaches} coaches numbered {@code S1-01 ... Sn-mm}. */
    public static Train withCoaches(String id, String number, String name, int coaches, int seatsPerCoach) {
        if (coaches <= 0 || seatsPerCoach <= 0) {
            throw new InvalidRequestException(
                    "Coach and seat counts must be positive, got " + coaches + "x" + seatsPerCoach);
        }
        List<String> seats = new ArrayList<>(coaches * seatsPerCoach);
        for (int coach = 1; coach <= coaches; coach++) {
            for (int seat = 1; seat <= seatsPerCoach; seat++) {
                seats.add("S%d-%02d".formatted(coach, seat));
            }
        }
        return new Train(id, number, name, seats);
    }

    public int seatCount() {
        return seatNumbers.size();
    }

    @Override
    public String toString() {
        return number + " " + name;
    }
}
