package com.sibang.hankki.reservation.application.port.in;

import com.sibang.hankki.reservation.domain.model.ReservationPreOrder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface ReservationPreOrderUseCase {

    Optional<PreOrderView> find(UUID reservationId);

    Map<UUID, PreOrderView> findAll(Collection<UUID> reservationIds);

    /** API shape shared by customer, owner and system-admin reservation responses. */
    record PreOrderView(
            UUID id,
            String status,
            String paymentMode,
            BigDecimal subtotal,
            String currency,
            List<ReservationPreOrder.Item> items,
            String declineReason,
            Instant decidedAt) {

        public static PreOrderView from(ReservationPreOrder preOrder) {
            return preOrder == null ? null : new PreOrderView(
                    preOrder.id(), preOrder.status().name(), preOrder.paymentMode(), preOrder.subtotal(),
                    preOrder.currency(), preOrder.items(), preOrder.declineReason(), preOrder.decidedAt());
        }
    }
}
