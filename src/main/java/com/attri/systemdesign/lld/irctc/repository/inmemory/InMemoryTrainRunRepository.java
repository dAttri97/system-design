package com.attri.systemdesign.lld.irctc.repository.inmemory;

import com.attri.systemdesign.lld.irctc.model.RunKey;
import com.attri.systemdesign.lld.irctc.model.TrainRun;
import com.attri.systemdesign.lld.irctc.repository.TrainRunRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryTrainRunRepository implements TrainRunRepository {

    private final Map<String, TrainRun> runsById = new ConcurrentHashMap<>();

    @Override
    public Optional<TrainRun> find(RunKey key) {
        return key == null ? Optional.empty() : Optional.ofNullable(runsById.get(key.id()));
    }

    @Override
    public TrainRun findOrCreate(RunKey key, String trainId) {
        // Atomic per key: concurrent first-bookings on the same date share one run, and therefore
        // one seat inventory.
        return runsById.computeIfAbsent(key.id(), ignored -> new TrainRun(key, trainId));
    }

    @Override
    public List<TrainRun> findAll() {
        List<TrainRun> runs = new ArrayList<>(runsById.values());
        runs.sort(Comparator.comparing(TrainRun::runDate).thenComparing(TrainRun::id));
        return runs;
    }
}
