package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.model.Train;

import java.util.List;
import java.util.Optional;

public interface TrainRepository {

    Train save(Train train);

    Optional<Train> findById(String id);

    List<Train> findAll();
}
