package com.attri.systemdesign.lld.irctc.repository.inmemory;

import com.attri.systemdesign.lld.irctc.model.Train;
import com.attri.systemdesign.lld.irctc.repository.TrainRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryTrainRepository implements TrainRepository {

    private final Map<String, Train> trainsById = new ConcurrentHashMap<>();

    @Override
    public Train save(Train train) {
        trainsById.put(train.id(), train);
        return train;
    }

    @Override
    public Optional<Train> findById(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(trainsById.get(id));
    }

    @Override
    public List<Train> findAll() {
        List<Train> trains = new ArrayList<>(trainsById.values());
        trains.sort(Comparator.comparing(Train::number));
        return trains;
    }
}
