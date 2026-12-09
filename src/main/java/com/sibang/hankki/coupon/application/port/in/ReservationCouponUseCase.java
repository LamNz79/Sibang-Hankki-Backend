package com.sibang.hankki.coupon.application.port.in;

import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The coupon attached to a reservation (APPLIED or CONFIRMED), for reservation responses. */
public interface ReservationCouponUseCase {

    Optional<ReservationCouponView> find(UUID reservationId);

    Map<UUID, ReservationCouponView> findAll(Collection<UUID> reservationIds);

    record ReservationCouponView(
            UUID couponId,
            String title,
            FundedBy fundedBy,
            DiscountType discountType,
            BigDecimal discountValue,
            BigDecimal maxDiscount,
            BigDecimal minSpend,
            RedemptionStatus status,
            BigDecimal billAmount,
            BigDecimal discountAmount) {
    }
}
