package com.sibang.hankki.coupon.application.port.out;

import com.sibang.hankki.coupon.application.model.CouponRule;
import com.sibang.hankki.coupon.application.model.CustomerCoupon;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.SettlementRow;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface CouponPort {

    Optional<UUID> findRestaurantIdBySlug(String slug);

    boolean platformCouponsEnabled(UUID restaurantId);

    /**
     * Active rules inside their window and not sold out: the restaurant's own, plus PLATFORM if includePlatform.
     * A null restaurantId lists PLATFORM rules only.
     */
    List<CouponRule> findClaimableRules(UUID restaurantId, boolean includePlatform, Instant now);

    Set<UUID> findClaimedRuleIds(UUID userId, Collection<UUID> ruleIds);

    /** STANDARD rules only (reward/birthday templates are managed by the reward module). restaurantId null with PLATFORM. */
    List<CouponRule> findRules(FundedBy fundedBy, UUID restaurantId);

    /** STANDARD rules only. */
    Optional<CouponRule> findRule(UUID ruleId);

    /** Any kind, for the budget lock at confirmation. */
    Optional<CouponRule> lockRule(UUID ruleId);

    /** STANDARD rules only, locked, for edits. */
    Optional<CouponRule> lockStandardRule(UUID ruleId);

    void insertRule(CouponRule rule, UUID actorUserId);

    void updateRule(CouponRule rule, Instant now);

    /** false when the user already holds a coupon of this rule. */
    boolean insertIssuedCoupon(UUID id, UUID ruleId, UUID userId, Instant now);

    /** Conditional increment: false when the rule is inactive, outside its window or sold out. */
    boolean incrementIssuedCount(UUID ruleId, Instant now);

    void deleteIssuedCoupon(UUID couponId);

    /** couponId null lists all of the user's coupons, newest first. */
    List<CustomerCoupon> findCustomerCoupons(UUID userId, UUID couponId);

    /** Locks the issued coupon row (FOR UPDATE). */
    boolean lockIssuedCoupon(UUID couponId, UUID userId);

    /** Locks the reservation row (FOR UPDATE), scoped to the customer or to the restaurant (the other is null). */
    Optional<ReservationState> lockReservation(UUID reservationId, UUID customerId, UUID restaurantId);

    /** The reservation's non-RELEASED redemption, locked (FOR UPDATE). */
    Optional<Redemption> lockActiveRedemption(UUID reservationId);

    void insertRedemption(UUID id, UUID couponId, UUID reservationId, Instant now);

    void release(UUID redemptionId, String reason, Instant now);

    void confirm(UUID redemptionId, BigDecimal billAmount, BigDecimal discountAmount, UUID actorUserId, Instant now);

    BigDecimal confirmedDiscountTotal(UUID ruleId);

    Map<UUID, ReservationCouponView> findReservationCoupons(Collection<UUID> reservationIds);

    /** CONFIRMED PLATFORM redemptions with confirmed_at in [from, to), per restaurant. */
    List<SettlementRow> settlement(Instant from, Instant to);

    record ReservationState(UUID id, UUID restaurantId, Instant startsAt, String status, String visitStatus) {
    }

    record Redemption(UUID id, UUID couponId, RedemptionStatus status, CouponRule rule) {
    }
}
