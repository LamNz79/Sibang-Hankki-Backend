package com.sibang.hankki.coupon.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CouponRuleTest {

    private static final Instant FROM = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant UNTIL = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    void amountDiscountNeverExceedsTheBill() {
        CouponRule rule = rule(DiscountType.AMOUNT, "50000", null);
        assertThat(rule.discountFor(new BigDecimal("200000"))).isEqualByComparingTo("50000");
        assertThat(rule.discountFor(new BigDecimal("30000"))).isEqualByComparingTo("30000");
    }

    @Test
    void percentDiscountIsFlooredAndCapped() {
        assertThat(rule(DiscountType.PERCENT, "10", null).discountFor(new BigDecimal("123456")))
                .isEqualByComparingTo("12345");
        assertThat(rule(DiscountType.PERCENT, "15", "30000").discountFor(new BigDecimal("1000000")))
                .isEqualByComparingTo("30000");
        assertThat(rule(DiscountType.PERCENT, "15", "30000").discountFor(new BigDecimal("100001")))
                .isEqualByComparingTo("15000");
    }

    @Test
    void validityWindowIncludesStartAndExcludesEnd() {
        CouponRule rule = rule(DiscountType.AMOUNT, "1000", null);
        assertThat(rule.covers(FROM)).isTrue();
        assertThat(rule.covers(UNTIL.minusSeconds(1))).isTrue();
        assertThat(rule.covers(UNTIL)).isFalse();
        assertThat(rule.covers(FROM.minusSeconds(1))).isFalse();
    }

    private static CouponRule rule(DiscountType type, String value, String maxDiscount) {
        return new CouponRule(UUID.randomUUID(), FundedBy.PLATFORM, null, "t", null, type, new BigDecimal(value),
                maxDiscount == null ? null : new BigDecimal(maxDiscount), null, FROM, UNTIL, null, 0, null, true,
                FROM, FROM);
    }
}
