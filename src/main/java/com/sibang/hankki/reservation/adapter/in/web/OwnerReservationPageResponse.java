package com.sibang.hankki.reservation.adapter.in.web;

import com.sibang.hankki.reservation.application.port.in.OwnerReservationReadUseCase.OwnerReservationPage;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase.PreOrderView;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record OwnerReservationPageResponse(
        List<OwnerReservationResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        Summary summary) {

    static OwnerReservationPageResponse from(
            OwnerReservationPage result,
            Map<UUID, PreOrderView> preOrders,
            Map<UUID, ReservationCouponView> coupons,
            String restaurantTimezone) {
        return new OwnerReservationPageResponse(
                result.items().stream()
                        .map(reservation -> OwnerReservationResponse.from(
                                reservation, null, preOrders.get(reservation.id()), coupons.get(reservation.id()),
                                restaurantTimezone))
                        .toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages(),
                new Summary(
                        result.summary().confirmed(),
                        result.summary().checkedIn(),
                        result.summary().cancelled(),
                        result.summary().noShow()));
    }

    public record Summary(long confirmed, long checkedIn, long cancelled, long noShow) {
    }
}
