package com.sibang.hankki.reservation.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Snapshot of the menu items a customer ordered with a reservation; paid at the restaurant, never online. */
public record ReservationPreOrder(
        UUID id,
        UUID reservationId,
        UUID restaurantId,
        ReservationPreOrderStatus status,
        String paymentMode,
        BigDecimal subtotal,
        String currency,
        String declineReason,
        UUID decidedBy,
        Instant decidedAt,
        int version,
        List<Item> items) {

    public static final String PAY_AT_RESTAURANT = "PAY_AT_RESTAURANT";

    public record Item(UUID menuId, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal) {
    }
}
