package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.model.Schedule;

import java.util.List;
import java.util.Optional;

public interface ScheduleRepository {

    Schedule save(Schedule schedule);

    Optional<Schedule> findById(String id);

    List<Schedule> findByTrainId(String trainId);

    /**
     * Every schedule whose route touches {@code stationCode}, in any position.
     * <p>
     * Search always starts from an origin station, so this is the index that keeps a search from
     * scanning the whole timetable - the equivalent of an index on {@code route_stop.station_id}.
     */
    List<Schedule> findServing(String stationCode);

    List<Schedule> findAll();
}
