package com.sibang.hankki.coupon.application;

import com.sibang.hankki.coupon.application.exception.CouponException;
import com.sibang.hankki.coupon.application.exception.CouponException.Code;
import com.sibang.hankki.coupon.application.model.CouponRule;
import com.sibang.hankki.coupon.application.model.CustomerCoupon;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase;
import com.sibang.hankki.coupon.application.port.out.CouponPort;
import com.sibang.hankki.coupon.application.port.out.CouponPort.Redemption;
import com.sibang.hankki.coupon.application.port.out.CouponPort.ReservationState;
import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import com.sibang.hankki.reward.application.port.in.RewardEventUseCase;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CouponService implements CouponUseCase, ReservationCouponUseCase {

    static final ZoneId SETTLEMENT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Set<String> UPCOMING_STATUSES = Set.of("PENDING", "ALTERNATIVE_PROPOSED", "CONFIRMED");
    private static final Set<String> CHECKED_IN_VISITS = Set.of("ARRIVED", "SEATED", "COMPLETED");
    private static final int MAX_TITLE = 120;
    private static final int MAX_TEXT = 500;

    private final CouponPort port;
    private final RewardEventUseCase rewards;
    private final Clock clock;

    public CouponService(CouponPort port, RewardEventUseCase rewards, Clock clock) {
        this.port = port;
        this.rewards = rewards;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PublicCoupon> restaurantCoupons(String slug, UUID customerId) {
        UUID restaurantId = port.findRestaurantIdBySlug(slug)
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Restaurant not found"));
        List<CouponRule> rules = port.findClaimableRules(
                restaurantId, port.platformCouponsEnabled(restaurantId), clock.instant());
        Set<UUID> claimed = customerId == null ? Set.of()
                : port.findClaimedRuleIds(customerId, rules.stream().map(CouponRule::id).toList());
        return rules.stream()
                .map(rule -> new PublicCoupon(rule, customerId == null ? null : claimed.contains(rule.id())))
                .toList();
    }

    @Override
    @Transactional
    public List<WalletCoupon> customerCoupons(UUID customerId) {
        Instant now = clock.instant();
        issuePlatformCoupons(customerId, now);
        rewards.issueBirthdayCouponIfDue(customerId);
        return port.findCustomerCoupons(customerId, null).stream()
                .map(coupon -> new WalletCoupon(coupon, coupon.status(now))).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public WalletCoupon customerCoupon(UUID couponId, UUID customerId) {
        CustomerCoupon coupon = findCoupon(couponId, customerId);
        return new WalletCoupon(coupon, coupon.status(clock.instant()));
    }

    @Override
    @Transactional
    public WalletCoupon claim(UUID ruleId, UUID customerId) {
        if (ruleId == null) {
            throw invalid("ruleId is required");
        }
        Instant now = clock.instant();
        CouponRule rule = port.findRule(ruleId)
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Coupon not found"));
        UUID couponId = UUID.randomUUID();
        if (!port.insertIssuedCoupon(couponId, ruleId, customerId, now)) {
            throw new CouponException(Code.COUPON_ALREADY_CLAIMED, "This coupon was already claimed");
        }
        // Throwing here rolls the issued coupon back.
        if (!port.incrementIssuedCount(ruleId, now)) {
            if (!rule.active() || !now.isBefore(rule.validUntil())) {
                throw new CouponException(Code.COUPON_EXPIRED, "This coupon has expired");
            }
            if (now.isBefore(rule.validFrom())) {
                throw new CouponException(Code.COUPON_NOT_AVAILABLE, "This coupon cannot be claimed yet");
            }
            throw new CouponException(Code.COUPON_SOLD_OUT, "This coupon is sold out");
        }
        return customerCoupon(couponId, customerId);
    }

    @Override
    @Transactional
    public ReservationCouponView attach(UUID reservationId, UUID customerId, UUID couponId) {
        if (couponId == null) {
            throw invalid("couponId is required");
        }
        ReservationState reservation = requireUpcoming(port.lockReservation(reservationId, customerId, null)
                .orElseThrow(() -> reservationNotFound()));
        if (!port.lockIssuedCoupon(couponId, customerId)) {
            throw new CouponException(Code.COUPON_NOT_FOUND, "Coupon not found");
        }
        CustomerCoupon coupon = findCoupon(couponId, customerId);
        if (coupon.redemptionStatus() == RedemptionStatus.APPLIED && reservationId.equals(coupon.reservationId())) {
            return find(reservationId).orElseThrow();
        }
        switch (coupon.status(clock.instant())) {
            case USED -> throw new CouponException(Code.COUPON_ALREADY_USED, "This coupon was already used");
            case EXPIRED -> throw new CouponException(Code.COUPON_EXPIRED, "This coupon has expired");
            case APPLIED -> throw new CouponException(Code.COUPON_NOT_AVAILABLE,
                    "This coupon is attached to another reservation");
            case AVAILABLE -> { }
        }
        CouponRule rule = coupon.rule();
        if (!rule.covers(reservation.startsAt())) {
            throw notApplicable("This coupon is not valid on the reservation date");
        }
        if (rule.fundedBy() == FundedBy.RESTAURANT && !rule.restaurantId().equals(reservation.restaurantId())) {
            throw notApplicable("This coupon is for another restaurant");
        }
        if (rule.fundedBy() == FundedBy.PLATFORM && !port.platformCouponsEnabled(reservation.restaurantId())) {
            throw notApplicable("This restaurant does not accept Sibang coupons");
        }
        Instant now = clock.instant();
        port.lockActiveRedemption(reservationId).ifPresent(previous -> {
            if (previous.status() == RedemptionStatus.CONFIRMED) {
                throw new CouponException(Code.COUPON_RESERVATION_STATE, "This reservation already used a coupon");
            }
            port.release(previous.id(), "REPLACED", now);
        });
        port.insertRedemption(UUID.randomUUID(), couponId, reservationId, now);
        return find(reservationId).orElseThrow();
    }

    @Override
    @Transactional
    public void detach(UUID reservationId, UUID customerId) {
        requireUpcoming(port.lockReservation(reservationId, customerId, null)
                .orElseThrow(() -> reservationNotFound()));
        Optional<Redemption> redemption = port.lockActiveRedemption(reservationId);
        if (redemption.isPresent() && redemption.get().status() == RedemptionStatus.APPLIED) {
            port.release(redemption.get().id(), "DETACHED", clock.instant());
        }
    }

    @Override
    @Transactional
    public ReservationCouponView confirm(
            UUID reservationId, UUID restaurantId, UUID actorUserId, BigDecimal billAmount) {
        if (billAmount == null || billAmount.signum() <= 0 || !wholeVnd(billAmount)) {
            throw invalid("billAmount must be a positive whole VND amount");
        }
        ReservationState reservation = port.lockReservation(reservationId, null, restaurantId)
                .orElseThrow(() -> reservationNotFound());
        if (!"CONFIRMED".equals(reservation.status()) || !CHECKED_IN_VISITS.contains(reservation.visitStatus())) {
            throw new CouponException(Code.COUPON_RESERVATION_STATE, "Coupons are confirmed at or after check-in");
        }
        Redemption redemption = port.lockActiveRedemption(reservationId)
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Reservation has no coupon"));
        if (redemption.status() == RedemptionStatus.CONFIRMED) {
            throw new CouponException(Code.COUPON_ALREADY_USED, "This coupon was already confirmed");
        }
        CouponRule rule = redemption.rule();
        if (!rule.active()) {
            throw new CouponException(Code.COUPON_EXPIRED, "This coupon has been deactivated");
        }
        if (rule.minSpend() != null && billAmount.compareTo(rule.minSpend()) < 0) {
            throw new CouponException(Code.COUPON_MIN_SPEND,
                    "The bill must be at least " + rule.minSpend().stripTrailingZeros().toPlainString() + " VND");
        }
        BigDecimal discount = rule.discountFor(billAmount);
        if (rule.fundedBy() == FundedBy.PLATFORM && rule.budget() != null) {
            // The rule lock serializes confirmations of the same rule so the budget cannot be overspent.
            port.lockRule(rule.id());
            if (port.confirmedDiscountTotal(rule.id()).add(discount).compareTo(rule.budget()) > 0) {
                throw new CouponException(Code.COUPON_BUDGET_EXCEEDED, "This coupon's budget is used up");
            }
        }
        port.confirm(redemption.id(), billAmount, discount, actorUserId, clock.instant());
        return find(reservationId).orElseThrow();
    }

    @Override
    @Transactional
    public void reject(UUID reservationId, UUID restaurantId, UUID actorUserId, String reason) {
        String normalized = text(reason, "reason", MAX_TEXT, true);
        port.lockReservation(reservationId, null, restaurantId).orElseThrow(() -> reservationNotFound());
        Redemption redemption = port.lockActiveRedemption(reservationId)
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Reservation has no coupon"));
        if (redemption.status() == RedemptionStatus.CONFIRMED) {
            throw new CouponException(Code.COUPON_ALREADY_USED, "This coupon was already confirmed");
        }
        port.release(redemption.id(), normalized, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CouponRule> restaurantRules(UUID restaurantId) {
        return port.findRules(FundedBy.RESTAURANT, restaurantId);
    }

    @Override
    @Transactional
    public CouponRule createRestaurantRule(UUID restaurantId, UUID actorUserId, RuleCommand command) {
        return create(FundedBy.RESTAURANT, restaurantId, actorUserId, command);
    }

    @Override
    @Transactional
    public CouponRule updateRestaurantRule(UUID ruleId, UUID restaurantId, RuleCommand command) {
        CouponRule current = port.lockStandardRule(ruleId)
                .filter(rule -> rule.fundedBy() == FundedBy.RESTAURANT && restaurantId.equals(rule.restaurantId()))
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Coupon not found"));
        return update(current, command);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CouponRule> platformRules() {
        return port.findRules(FundedBy.PLATFORM, null);
    }

    @Override
    @Transactional
    public CouponRule createPlatformRule(UUID actorUserId, RuleCommand command) {
        return create(FundedBy.PLATFORM, null, actorUserId, command);
    }

    @Override
    @Transactional
    public CouponRule updatePlatformRule(UUID ruleId, RuleCommand command) {
        CouponRule current = port.lockStandardRule(ruleId)
                .filter(rule -> rule.fundedBy() == FundedBy.PLATFORM)
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Coupon not found"));
        return update(current, command);
    }

    @Override
    @Transactional(readOnly = true)
    public Settlement settlement(String month) {
        YearMonth yearMonth;
        try {
            yearMonth = YearMonth.parse(month == null ? "" : month);
        } catch (DateTimeParseException exception) {
            throw invalid("month must be YYYY-MM");
        }
        List<SettlementRow> rows = port.settlement(
                yearMonth.atDay(1).atStartOfDay(SETTLEMENT_ZONE).toInstant(),
                yearMonth.plusMonths(1).atDay(1).atStartOfDay(SETTLEMENT_ZONE).toInstant());
        return new Settlement(yearMonth, rows, rows.stream().mapToLong(SettlementRow::redemptionCount).sum(),
                rows.stream().map(SettlementRow::discountTotal).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ReservationCouponView> find(UUID reservationId) {
        return Optional.ofNullable(port.findReservationCoupons(List.of(reservationId)).get(reservationId));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, ReservationCouponView> findAll(Collection<UUID> reservationIds) {
        return reservationIds.isEmpty() ? Map.of() : port.findReservationCoupons(reservationIds);
    }

    /**
     * Platform coupons need no claim: a customer gets each live one the first time their wallet loads.
     * issueLimit still caps how many customers receive it.
     */
    private void issuePlatformCoupons(UUID customerId, Instant now) {
        // A null restaurant matches no restaurant rule, so this lists the live PLATFORM rules only.
        List<CouponRule> rules = port.findClaimableRules(null, true, now);
        Set<UUID> held = port.findClaimedRuleIds(customerId, rules.stream().map(CouponRule::id).toList());
        for (CouponRule rule : rules) {
            UUID couponId = UUID.randomUUID();
            if (!held.contains(rule.id()) && port.insertIssuedCoupon(couponId, rule.id(), customerId, now)
                    && !port.incrementIssuedCount(rule.id(), now)) {
                port.deleteIssuedCoupon(couponId); // sold out in the meantime
            }
        }
    }

    private CouponRule create(FundedBy fundedBy, UUID restaurantId, UUID actorUserId, RuleCommand command) {
        Instant now = clock.instant();
        CouponRule rule = validated(new CouponRule(UUID.randomUUID(), fundedBy, restaurantId, null, null, null,
                null, null, null, null, null, null, 0, null, true, now, now), command);
        port.insertRule(rule, actorUserId);
        return port.findRule(rule.id()).orElseThrow();
    }

    private CouponRule update(CouponRule current, RuleCommand command) {
        CouponRule rule = validated(current, command);
        port.updateRule(rule, clock.instant());
        return port.findRule(rule.id()).orElseThrow();
    }

    /** Applies the command to base (fundedBy, restaurant, issuedCount and timestamps are kept) and validates. */
    private CouponRule validated(CouponRule base, RuleCommand command) {
        if (command == null) {
            throw invalid("Request body is required");
        }
        DiscountType type;
        try {
            type = DiscountType.valueOf(String.valueOf(command.discountType()));
        } catch (IllegalArgumentException exception) {
            throw invalid("discountType must be AMOUNT or PERCENT");
        }
        BigDecimal value = command.discountValue();
        if (value == null || value.signum() <= 0 || !wholeVnd(value)) {
            throw invalid("discountValue must be a positive whole number");
        }
        if (type == DiscountType.PERCENT && value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw invalid("A PERCENT discountValue must be between 1 and 100");
        }
        if (command.maxDiscount() != null && (type != DiscountType.PERCENT
                || command.maxDiscount().signum() <= 0 || !wholeVnd(command.maxDiscount()))) {
            throw invalid("maxDiscount is a positive whole VND cap, for PERCENT coupons only");
        }
        if (command.minSpend() != null && (command.minSpend().signum() <= 0 || !wholeVnd(command.minSpend()))) {
            throw invalid("minSpend must be a positive whole VND amount");
        }
        if (command.validFrom() == null || command.validUntil() == null
                || !command.validUntil().isAfter(command.validFrom())) {
            throw invalid("validFrom and validUntil are required, and validUntil must be after validFrom");
        }
        if (command.issueLimit() != null && (command.issueLimit() <= 0 || command.issueLimit() < base.issuedCount())) {
            throw invalid("issueLimit must be positive and not below the number already claimed");
        }
        if (command.budget() != null && (base.fundedBy() != FundedBy.PLATFORM
                || command.budget().signum() <= 0 || !wholeVnd(command.budget()))) {
            throw invalid("budget is a positive whole VND amount, for platform coupons only");
        }
        return new CouponRule(base.id(), base.fundedBy(), base.restaurantId(),
                text(command.title(), "title", MAX_TITLE, true), text(command.description(), "description", 2000, false),
                type, value, command.maxDiscount(), command.minSpend(), command.validFrom(), command.validUntil(),
                command.issueLimit(), base.issuedCount(), command.budget(),
                command.active() == null ? base.active() : command.active(), base.createdAt(), base.updatedAt());
    }

    private CustomerCoupon findCoupon(UUID couponId, UUID customerId) {
        return port.findCustomerCoupons(customerId, couponId).stream().findFirst()
                .orElseThrow(() -> new CouponException(Code.COUPON_NOT_FOUND, "Coupon not found"));
    }

    private static ReservationState requireUpcoming(ReservationState reservation) {
        if (!UPCOMING_STATUSES.contains(reservation.status())
                || (reservation.visitStatus() != null && !"EXPECTED".equals(reservation.visitStatus()))) {
            throw new CouponException(Code.COUPON_RESERVATION_STATE, "The reservation is no longer upcoming");
        }
        return reservation;
    }

    private static boolean wholeVnd(BigDecimal amount) {
        return amount.stripTrailingZeros().scale() <= 0;
    }

    private static String text(String value, String field, int max, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw invalid(field + " is required");
            }
            return null;
        }
        String normalized = value.strip();
        if (normalized.length() > max) {
            throw invalid(field + " must not exceed " + max + " characters");
        }
        return normalized;
    }

    private static CouponException invalid(String message) {
        return new CouponException(Code.COUPON_INVALID_REQUEST, message);
    }

    private static CouponException notApplicable(String message) {
        return new CouponException(Code.COUPON_NOT_APPLICABLE, message);
    }

    private static CouponException reservationNotFound() {
        return new CouponException(Code.COUPON_RESERVATION_NOT_FOUND, "Reservation not found");
    }
}
