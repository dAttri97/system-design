package com.attri.systemdesign.lld.irctc.repository.inmemory;

import com.attri.systemdesign.lld.irctc.model.RouteStop;
import com.attri.systemdesign.lld.irctc.model.Schedule;
import com.attri.systemdesign.lld.irctc.repository.ScheduleRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps a {@code station -> schedules} index alongside the rows.
 * <p>
 * Search would otherwise scan every schedule in the timetable to answer one A->B query. The index
 * is safe to maintain here because a {@link Schedule} is immutable: a mutable route would silently
 * stale it.
 */
public final class InMemoryScheduleRepository implements ScheduleRepository {

    private final Map<String, Schedule> schedulesById = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> scheduleIdsByStation = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> scheduleIdsByTrain = new ConcurrentHashMap<>();

    @Override
    public Schedule save(Schedule schedule) {
        schedulesById.put(schedule.id(), schedule);
        for (RouteStop stop : schedule.stops()) {
            scheduleIdsByStation
                    .computeIfAbsent(stop.stationCode(), key -> ConcurrentHashMap.newKeySet())
                    .add(schedule.id());
        }
        scheduleIdsByTrain
                .computeIfAbsent(schedule.trainId(), key -> ConcurrentHashMap.newKeySet())
                .add(schedule.id());
        return schedule;
    }

    @Override
    public Optional<Schedule> findById(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(schedulesById.get(id));
    }

    @Override
    public List<Schedule> findByTrainId(String trainId) {
        return resolve(scheduleIdsByTrain.get(trainId));
    }

    @Override
    public List<Schedule> findServing(String stationCode) {
        return stationCode == null ? List.of() : resolve(scheduleIdsByStation.get(stationCode.toUpperCase()));
    }

    @Override
    public List<Schedule> findAll() {
        return List.copyOf(schedulesById.values());
    }

    private List<Schedule> resolve(Set<String> ids) {
        if (ids == null) {
            return List.of();
        }
        List<Schedule> schedules = new ArrayList<>(ids.size());
        ids.forEach(id -> findById(id).ifPresent(schedules::add));
        return schedules;
    }
}
