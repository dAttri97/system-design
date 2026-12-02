package com.attri.systemdesign.lld.irctc.policy;

import com.attri.systemdesign.lld.irctc.model.RouteSegment;
import com.attri.systemdesign.lld.irctc.model.SeatState;

/**
 * V1 (PRD scope): once a seat is held or booked for any segment, it is gone for the whole run.
 * <p>
 * Conservative and never wrong - it can only under-sell, never double-book - which is the right
 * trade for a first cut, since partial-segment resale also needs fare splitting and a story for
 * what happens when one leg is cancelled.
 */
public final class WholeRunOccupancyPolicy implements SeatOccupancyPolicy {

    public static final WholeRunOccupancyPolicy INSTANCE = new WholeRunOccupancyPolicy();

    private WholeRunOccupancyPolicy() {
    }

    @Override
    public boolean blocks(SeatState occupant, RouteSegment requested) {
        return true;
    }

    @Override
    public String toString() {
        return "whole-run occupancy";
    }
}
