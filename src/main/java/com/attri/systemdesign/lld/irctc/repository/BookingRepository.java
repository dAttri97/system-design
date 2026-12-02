package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.model.Booking;
import com.attri.systemdesign.lld.irctc.model.BookingStatus;

import java.util.List;
import java.util.Optional;

/**
 * The full booking history, expired and cancelled ones included.
 * <p>
 * Which seats are actually <em>held</em> is a separate question answered by {@link SeatInventory};
 * this repository never decides availability.
 */
public interface BookingRepository {

    Booking save(Booking booking);

    Optional<Booking> findById(String id);

    /** Most recent first. */
    List<Booking> findByUserId(String userId);

    /** Used when an admin cancels a run and the affected riders have to be found (FR3). */
    List<Booking> findByTrainRunId(String trainRunId);

    List<Booking> findByStatus(BookingStatus status);
}
