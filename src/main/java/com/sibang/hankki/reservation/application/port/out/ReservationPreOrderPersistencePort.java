package com.sibang.hankki.reservation.application.port.out;

import com.sibang.hankki.reservation.domain.model.ReservationPreOrder;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrderStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface ReservationPreOrderPersistencePort {

    void create(ReservationPreOrder preOrder);

    Optional<ReservationPreOrder> findByReservationId(UUID reservationId);

    Map<UUID, ReservationPreOrder> findByReservationIds(Collection<UUID> reservationIds);

    /** Moves a SUBMITTED pre-order to ACCEPTED/DECLINED; false when the status or version no longer matches. */
    boolean decide(ReservationPreOrder preOrder, ReservationPreOrderStatus status, String declineReason,
            UUID decidedBy, Instant decidedAt);

    /** Cancels a SUBMITTED or ACCEPTED pre-order; true when one was cancelled. */
    boolean cancelOpenByReservationId(UUID reservationId, Instant now);
}
