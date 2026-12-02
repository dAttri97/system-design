package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.model.RunKey;
import com.attri.systemdesign.lld.irctc.model.TrainRun;

import java.util.List;
import java.util.Optional;

/**
 * Runs are materialised lazily, on the first write that needs one.
 * <p>
 * Search only {@link #find(RunKey)}s - a date with no row yet simply has nothing held on it - so
 * browsing never writes. {@link #findOrCreate} must be atomic per key: two riders booking the very
 * first seat of a run at the same instant getting two run rows would mean two seat inventories,
 * and the double-booking guard would silently protect nothing.
 */
public interface TrainRunRepository {

    Optional<TrainRun> find(RunKey key);

    TrainRun findOrCreate(RunKey key, String trainId);

    List<TrainRun> findAll();
}
