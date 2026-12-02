package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.model.Train;
import com.attri.systemdesign.lld.irctc.model.TrainRun;
import com.attri.systemdesign.lld.irctc.policy.SeatOccupancyPolicy;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hands out the one {@link SeatInventory} per run.
 * <p>
 * {@code computeIfAbsent} guarantees a single instance even when two riders book the very first
 * seat of a run simultaneously - if each got its own inventory, each would compare-and-set its own
 * copy of the seat and both would "win". This is the in-memory stand-in for the unique constraint
 * on {@code (train_run_id, seat_number)}.
 * <p>
 * {@link #peek(String)} exists so read paths can ask "has anything been held on this run yet?"
 * without materialising inventory for every date a rider happens to browse.
 */
public final class SeatInventoryRegistry {

    private final Map<String, SeatInventory> inventoriesByRunId = new ConcurrentHashMap<>();
    private final SeatOccupancyPolicy occupancyPolicy;

    public SeatInventoryRegistry(SeatOccupancyPolicy occupancyPolicy) {
        this.occupancyPolicy = occupancyPolicy;
    }

    public SeatInventory forRun(TrainRun run, Train train) {
        return inventoriesByRunId.computeIfAbsent(run.id(),
                runId -> new SeatInventory(runId, train.seatNumbers(), occupancyPolicy));
    }

    public Optional<SeatInventory> peek(String trainRunId) {
        return Optional.ofNullable(inventoriesByRunId.get(trainRunId));
    }

    public SeatOccupancyPolicy occupancyPolicy() {
        return occupancyPolicy;
    }
}
