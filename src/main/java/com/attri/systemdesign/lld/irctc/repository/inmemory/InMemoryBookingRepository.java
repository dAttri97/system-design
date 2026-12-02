package com.attri.systemdesign.lld.irctc.repository.inmemory;

import com.attri.systemdesign.lld.irctc.model.Booking;
import com.attri.systemdesign.lld.irctc.model.BookingStatus;
import com.attri.systemdesign.lld.irctc.repository.BookingRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class InMemoryBookingRepository implements BookingRepository {

    private final Map<String, Booking> bookingsById = new ConcurrentHashMap<>();
    private final Map<String, Queue<Booking>> bookingsByUserId = new ConcurrentHashMap<>();
    private final Map<String, Queue<Booking>> bookingsByRunId = new ConcurrentHashMap<>();

    @Override
    public Booking save(Booking booking) {
        // Bookings are append-only here; status changes mutate the object already in the map.
        if (bookingsById.putIfAbsent(booking.id(), booking) == null) {
            index(bookingsByUserId, booking.userId(), booking);
            index(bookingsByRunId, booking.trainRunId(), booking);
        }
        return booking;
    }

    @Override
    public Optional<Booking> findById(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(bookingsById.get(id));
    }

    @Override
    public List<Booking> findByUserId(String userId) {
        List<Booking> bookings = new ArrayList<>(bookingsByUserId.getOrDefault(userId, new ConcurrentLinkedQueue<>()));
        bookings.sort(Comparator.comparing(Booking::createdAt).reversed());
        return bookings;
    }

    @Override
    public List<Booking> findByTrainRunId(String trainRunId) {
        return List.copyOf(bookingsByRunId.getOrDefault(trainRunId, new ConcurrentLinkedQueue<>()));
    }

    @Override
    public List<Booking> findByStatus(BookingStatus status) {
        return bookingsById.values().stream().filter(booking -> booking.status() == status).toList();
    }

    private static void index(Map<String, Queue<Booking>> index, String key, Booking booking) {
        index.computeIfAbsent(key, ignored -> new ConcurrentLinkedQueue<>()).add(booking);
    }
}
