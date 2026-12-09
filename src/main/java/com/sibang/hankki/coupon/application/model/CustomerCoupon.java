package com.sibang.hankki.coupon.application.model;

import com.sibang.hankki.coupon.domain.model.CouponStatus;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import java.time.Instant;
import java.util.UUID;

/** A claimed coupon. redemption* describe its non-RELEASED redemption, if any. */
public record CustomerCoupon(
        UUID id,
        UUID userId,
        CouponRule rule,
        RestaurantRef restaurant,
        Instant issuedAt,
        RedemptionStatus redemptionStatus,
        UUID reservationId,
        Instant usedAt) {

    public CouponStatus status(Instant now) {
        if (redemptionStatus == RedemptionStatus.CONFIRMED) {
            return CouponStatus.USED;
        }
        if (!rule.active() || !now.isBefore(rule.validUntil())) {
            return CouponStatus.EXPIRED;
        }
        return redemptionStatus == RedemptionStatus.APPLIED ? CouponStatus.APPLIED : CouponStatus.AVAILABLE;
    }

    public record RestaurantRef(UUID id, String slug, String name) {
    }
}
