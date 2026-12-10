package com.sibang.hankki.reservation.application.port.in;

import com.sibang.hankki.reservation.domain.model.Reservation;
import java.util.Optional;
import java.util.UUID;

public interface OwnerReservationCommandUseCase {

    OwnerWalkInResult createWalkIn(OwnerWalkInCommand command);

    /**
     * Records a party staff already seated from the waitlist. Never rejected for capacity: a full slot is saved
     * as a capacity override. Empty when the restaurant has no active booking slot right now.
     */
    Optional<Reservation> recordSeatedWalkIn(SeatedWalkInCommand command);

    Reservation confirm(UUID reservationId, UUID restaurantId, UUID actorUserId);

    Reservation decline(UUID reservationId, UUID restaurantId, UUID actorUserId, String reason);

    Reservation cancel(UUID reservationId, UUID restaurantId, UUID actorUserId, String reason);

    Reservation checkIn(String checkInToken, UUID restaurantId, UUID actorUserId);

    Reservation checkIn(UUID reservationId, UUID restaurantId, UUID actorUserId);

    Reservation seat(UUID reservationId, UUID restaurantId, UUID actorUserId);

    Reservation complete(UUID reservationId, UUID restaurantId, UUID actorUserId);

    Reservation markNoShow(UUID reservationId, UUID restaurantId, UUID actorUserId);

    Reservation acceptPreOrder(UUID reservationId, UUID restaurantId, UUID actorUserId);

    Reservation declinePreOrder(UUID reservationId, UUID restaurantId, UUID actorUserId, String reason);

    record OwnerWalkInCommand(
            String idempotencyKey,
            UUID restaurantId,
            UUID actorUserId,
            String customerName,
            String customerPhone,
            int partySize,
            String specialRequest) {
    }

    record SeatedWalkInCommand(
            String idempotencyKey,
            UUID restaurantId,
            UUID actorUserId,
            UUID customerId,
            String customerName,
            String customerPhone,
            int partySize) {
    }

    record OwnerWalkInResult(Reservation reservation, boolean idempotentReplay) {
    }
}
