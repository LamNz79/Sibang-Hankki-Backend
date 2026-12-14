package com.sibang.hankki.reward.application.port.in;

import java.util.UUID;

/** Hooks other modules call inside their own transaction. */
public interface RewardEventUseCase {

    /** A visit moved to COMPLETED: earn a stamp (idempotent per reservation) and issue the reward on the goal. */
    void visitCompleted(UUID reservationId, UUID restaurantId, UUID customerId);

    /** Issues this year's birthday coupon when it is due (idempotent). */
    void issueBirthdayCouponIfDue(UUID customerId);
}
