package com.sibang.hankki.coupon.application.model;

import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

public record CouponRule(
        UUID id,
        FundedBy fundedBy,
        UUID restaurantId,
        String title,
        String description,
        DiscountType discountType,
        BigDecimal discountValue,
        BigDecimal maxDiscount,
        BigDecimal minSpend,
        Instant validFrom,
        Instant validUntil,
        Integer issueLimit,
        int issuedCount,
        BigDecimal budget,
        boolean active,
        Instant createdAt,
        Instant updatedAt) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** AMOUNT: min(value, bill). PERCENT: floor(bill * value / 100), capped by maxDiscount. */
    public BigDecimal discountFor(BigDecimal billAmount) {
        if (discountType == DiscountType.AMOUNT) {
            return discountValue.min(billAmount).setScale(0, RoundingMode.FLOOR);
        }
        BigDecimal discount = billAmount.multiply(discountValue).divide(HUNDRED, 0, RoundingMode.FLOOR);
        return maxDiscount == null ? discount : discount.min(maxDiscount).setScale(0, RoundingMode.FLOOR);
    }

    public boolean covers(Instant instant) {
        return !instant.isBefore(validFrom) && instant.isBefore(validUntil);
    }
}
