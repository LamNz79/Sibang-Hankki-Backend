package com.sibang.hankki.reservation.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase.PreOrderView;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.reservation.domain.model.ReservationProposal;
import java.time.Instant;
import java.util.UUID;

public record OwnerReservationResponse(
        UUID id,
        String reference,
        String customerName,
        String customerEmail,
        String customerPhone,
        String restaurantTimezone,
        Instant startsAt,
        Instant endsAt,
        int partySize,
        String status,
        String visitStatus,
        String specialRequest,
        String preOrderNote,
        Instant createdAt,
        Instant updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) AlternativeProposalResponse alternativeProposal,
        PreOrderView preOrder,
        ReservationCouponView coupon,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant cancelledByCustomerAt) {

    static OwnerReservationResponse from(
            Reservation reservation,
            ReservationProposal proposal,
            PreOrderView preOrder,
            ReservationCouponView coupon,
            String restaurantTimezone) {
        return from(reservation, proposal, preOrder, coupon, restaurantTimezone, null);
    }

    static OwnerReservationResponse from(
            Reservation reservation,
            ReservationProposal proposal,
            PreOrderView preOrder,
            ReservationCouponView coupon,
            String restaurantTimezone,
            Instant cancelledByCustomerAt) {
        return new OwnerReservationResponse(
                reservation.id(),
                reservation.reference(),
                reservation.customerName(),
                reservation.customerEmail(),
                reservation.customerPhone(),
                restaurantTimezone,
                reservation.startsAt(),
                reservation.endsAt(),
                reservation.partySize(),
                reservation.status().name(),
                reservation.visitStatus() == null ? null : reservation.visitStatus().name(),
                reservation.specialRequest(),
                reservation.preOrderNote(),
                reservation.createdAt(),
                reservation.updatedAt(),
                AlternativeProposalResponse.from(proposal),
                preOrder,
                coupon,
                cancelledByCustomerAt);
    }
}
