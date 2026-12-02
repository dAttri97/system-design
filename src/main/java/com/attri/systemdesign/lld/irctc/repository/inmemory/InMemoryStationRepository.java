package com.attri.systemdesign.lld.irctc.repository.inmemory;

import com.attri.systemdesign.lld.irctc.model.Station;
import com.attri.systemdesign.lld.irctc.repository.StationRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryStationRepository implements StationRepository {

    private final Map<String, Station> stationsByCode = new ConcurrentHashMap<>();

    @Override
    public Station save(Station station) {
        stationsByCode.put(station.code(), station);
        return station;
    }

    @Override
    public Optional<Station> findByCode(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(stationsByCode.get(code.toUpperCase()));
    }

    @Override
    public List<Station> findAll() {
        List<Station> stations = new ArrayList<>(stationsByCode.values());
        stations.sort(Comparator.comparing(Station::code));
        return stations;
    }
}
