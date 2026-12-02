package com.sibang.hankki.reservation.application.port.in;

import java.util.List;
import java.util.UUID;

public record CreateReservationCommand(
        String idempotencyKey,
        String restaurantSlug,
        String date,
        String time,
        int partySize,
        String customerName,
        String customerPhone,
        String customerEmail,
        String specialRequest,
        String preOrderNote,
        List<PreOrderItem> preOrderItems) {

    public CreateReservationCommand {
        preOrderItems = preOrderItems == null ? List.of() : preOrderItems;
    }

    public CreateReservationCommand(
            String idempotencyKey,
            String restaurantSlug,
            String date,
            String time,
            int partySize,
            String customerName,
            String customerPhone,
            String customerEmail,
            String specialRequest,
            String preOrderNote) {
        this(idempotencyKey, restaurantSlug, date, time, partySize, customerName, customerPhone, customerEmail,
                specialRequest, preOrderNote, List.of());
    }

    public record PreOrderItem(UUID menuId, int quantity) {
    }
}
