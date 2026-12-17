package com.sibang.hankki.reservation.application.port.in;

import com.sibang.hankki.reservation.domain.model.Reservation;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface OwnerReservationReadUseCase {

    List<Reservation> findAll(UUID restaurantId);

    /** When the customer, not the restaurant, cancelled: reservation id to cancellation time. */
    Map<UUID, Instant> findCustomerCancellations(List<Reservation> reservations);

    Reservation findById(UUID id, UUID restaurantId);

    String restaurantTimezone(UUID restaurantId);

    OwnerReservationPage findPage(
            UUID restaurantId,
            int page,
            int size,
            String query,
            String status,
            String dateFrom,
            String dateTo);

    record OwnerReservationPage(
            List<Reservation> items,
            int page,
            int size,
            long totalElements,
            int totalPages,
            OwnerReservationSummary summary) {
    }

    record OwnerReservationSummary(long confirmed, long checkedIn, long cancelled, long noShow) {
    }
}
