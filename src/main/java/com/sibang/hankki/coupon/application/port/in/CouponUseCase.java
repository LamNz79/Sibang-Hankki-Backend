package com.sibang.hankki.coupon.application.port.in;

import com.sibang.hankki.coupon.application.model.CouponRule;
import com.sibang.hankki.coupon.application.model.CustomerCoupon;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.coupon.domain.model.CouponStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

public interface CouponUseCase {

    /** customerId null means anonymous: claimed is then null. */
    List<PublicCoupon> restaurantCoupons(String slug, UUID customerId);

    List<WalletCoupon> customerCoupons(UUID customerId);

    WalletCoupon customerCoupon(UUID couponId, UUID customerId);

    WalletCoupon claim(UUID ruleId, UUID customerId);

    ReservationCouponView attach(UUID reservationId, UUID customerId, UUID couponId);

    void detach(UUID reservationId, UUID customerId);

    ReservationCouponView confirm(UUID reservationId, UUID restaurantId, UUID actorUserId, BigDecimal billAmount);

    void reject(UUID reservationId, UUID restaurantId, UUID actorUserId, String reason);

    List<CouponRule> restaurantRules(UUID restaurantId);

    CouponRule createRestaurantRule(UUID restaurantId, UUID actorUserId, RuleCommand command);

    CouponRule updateRestaurantRule(UUID ruleId, UUID restaurantId, RuleCommand command);

    List<CouponRule> platformRules();

    CouponRule createPlatformRule(UUID actorUserId, RuleCommand command);

    CouponRule updatePlatformRule(UUID ruleId, RuleCommand command);

    Settlement settlement(String month);

    /** active null means true on create and unchanged on update. budget is PLATFORM only. */
    record RuleCommand(
            String title,
            String description,
            String discountType,
            BigDecimal discountValue,
            BigDecimal maxDiscount,
            BigDecimal minSpend,
            Instant validFrom,
            Instant validUntil,
            Integer issueLimit,
            BigDecimal budget,
            Boolean active) {
    }

    record PublicCoupon(CouponRule rule, Boolean claimed) {
    }

    record WalletCoupon(CustomerCoupon coupon, CouponStatus status) {
    }

    record Settlement(YearMonth month, List<SettlementRow> restaurants, long totalCount, BigDecimal totalDiscount) {
    }

    record SettlementRow(UUID restaurantId, String restaurantSlug, String restaurantName, long redemptionCount,
            BigDecimal discountTotal) {
    }
}
