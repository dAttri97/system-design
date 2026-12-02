package com.attri.systemdesign.lld.irctc.policy;

import com.attri.systemdesign.lld.irctc.model.RouteSegment;
import com.attri.systemdesign.lld.irctc.model.SeatState;

/**
 * The real-IRCTC rule, kept out of the V1 default but implemented to show the seam: a seat booked
 * A->C is free again for D->F because those stop ranges do not overlap.
 * <p>
 * Correctness rests entirely on {@link RouteSegment} being half-open - the rider alighting at stop
 * C and the one boarding at C do not collide. Note what this changes upstream: availability is no
 * longer a single number per run, so search has to count per segment (which it already does).
 */
public final class SegmentOverlapOccupancyPolicy implements SeatOccupancyPolicy {

    public static final SegmentOverlapOccupancyPolicy INSTANCE = new SegmentOverlapOccupancyPolicy();

    private SegmentOverlapOccupancyPolicy() {
    }

    @Override
    public boolean blocks(SeatState occupant, RouteSegment requested) {
        return occupant.segment() == null || occupant.segment().overlaps(requested);
    }

    @Override
    public String toString() {
        return "segment-overlap occupancy";
    }
}
