package com.attri.systemdesign.lld.irctc.policy;

import com.attri.systemdesign.lld.irctc.model.RouteSegment;
import com.attri.systemdesign.lld.irctc.model.SeatState;

/**
 * Decides whether an existing occupant of a seat blocks a new request for {@code requested}.
 * <p>
 * This is the one rule that separates "a seat is sold for the whole run" from "a seat is sold per
 * leg", and the PRD puts the second one out of V1 scope while still asking for segment-aware
 * availability. Keeping it as a strategy means V1 ships the simple rule and the richer one is a
 * constructor argument away, with no change to the seat, the inventory or the services.
 * <p>
 * Implementations are consulted <em>inside</em> the seat's compare-and-set loop, so they must be
 * pure and cheap.
 */
@FunctionalInterface
public interface SeatOccupancyPolicy {

    /**
     * @param occupant the seat's current, still-active state
     * @param requested the segment the new rider wants
     * @return {@code true} if the occupant makes the seat unavailable for that segment
     */
    boolean blocks(SeatState occupant, RouteSegment requested);
}
