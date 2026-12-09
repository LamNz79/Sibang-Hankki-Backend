package com.sibang.hankki.coupon.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sibang.hankki.coupon.application.model.CouponRule;
import com.sibang.hankki.coupon.application.model.CustomerCoupon;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.PublicCoupon;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.WalletCoupon;
import com.sibang.hankki.coupon.domain.model.CouponStatus;
import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

final class CouponResponses {

    private CouponResponses() {
    }

    /** Owner and admin view of a rule. */
    record RuleResponse(
            UUID id, FundedBy fundedBy, UUID restaurantId, String title, String description,
            DiscountType discountType, BigDecimal discountValue, BigDecimal maxDiscount, BigDecimal minSpend,
            Instant validFrom, Instant validUntil, Integer issueLimit, int issuedCount, BigDecimal budget,
            boolean active, Instant createdAt, Instant updatedAt) {

        static RuleResponse from(CouponRule r) {
            return new RuleResponse(r.id(), r.fundedBy(), r.restaurantId(), r.title(), r.description(),
                    r.discountType(), r.discountValue(), r.maxDiscount(), r.minSpend(), r.validFrom(),
                    r.validUntil(), r.issueLimit(), r.issuedCount(), r.budget(), r.active(), r.createdAt(),
                    r.updatedAt());
        }
    }

    /** A claimable rule on the restaurant page; claimed only when a customer is signed in. */
    record PublicCouponResponse(
            UUID id, FundedBy fundedBy, String title, String description, DiscountType discountType,
            BigDecimal discountValue, BigDecimal maxDiscount, BigDecimal minSpend, Instant validFrom,
            Instant validUntil, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean claimed) {

        static PublicCouponResponse from(PublicCoupon coupon) {
            CouponRule r = coupon.rule();
            return new PublicCouponResponse(r.id(), r.fundedBy(), r.title(), r.description(), r.discountType(),
                    r.discountValue(), r.maxDiscount(), r.minSpend(), r.validFrom(), r.validUntil(), coupon.claimed());
        }
    }

    /** A coupon in the customer's wallet. */
    record WalletCouponResponse(
            UUID id, UUID ruleId, CouponStatus status, FundedBy fundedBy, String title, String description,
            DiscountType discountType, BigDecimal discountValue, BigDecimal maxDiscount, BigDecimal minSpend,
            Instant validFrom, Instant validUntil, CustomerCoupon.RestaurantRef restaurant, UUID reservationId,
            Instant issuedAt, Instant usedAt) {

        static WalletCouponResponse from(WalletCoupon wallet) {
            CustomerCoupon c = wallet.coupon();
            CouponRule r = c.rule();
            return new WalletCouponResponse(c.id(), r.id(), wallet.status(), r.fundedBy(), r.title(),
                    r.description(), r.discountType(), r.discountValue(), r.maxDiscount(), r.minSpend(),
                    r.validFrom(), r.validUntil(), c.restaurant(), c.reservationId(), c.issuedAt(), c.usedAt());
        }
    }
}
