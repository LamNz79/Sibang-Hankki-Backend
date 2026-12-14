package com.sibang.hankki.reward.application.port.in;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface RewardUseCase {

    /** GET /api/customer/rewards; issues this year's birthday coupon first when it is due. */
    RewardsSummary summary(UUID customerId);

    /** Set once by the customer; REWARD_BIRTH_DATE_LOCKED afterwards. */
    void setBirthDate(UUID customerId, LocalDate birthDate);

    /** Admin correction; keeps the original set time so the anti-abuse delay still holds. */
    void adminSetBirthDate(UUID customerId, LocalDate birthDate);

    /** null when the restaurant has no program yet. */
    Program program(UUID restaurantId);

    Program saveProgram(UUID restaurantId, UUID actorUserId, ProgramCommand command);

    /** null when no birthday coupon was set up yet. */
    BirthdayRule birthdayRule();

    BirthdayRule saveBirthdayRule(UUID actorUserId, BirthdayRuleCommand command);

    record RewardsSummary(
            LocalDate birthDate, List<StampCard> stampCards, BirthdayReward birthdayReward,
            List<Activity> recentActivity) {
    }

    record RestaurantRef(UUID id, String slug, String name) {
    }

    record StampCard(UUID programId, RestaurantRef restaurant, int goalVisits, int stamps, String rewardTitle) {
    }

    /** status: AVAILABLE, USED or EXPIRED. restaurant is null: the birthday coupon is a platform coupon. */
    record BirthdayReward(
            UUID couponId, String title, String status, Instant validFrom, Instant validUntil,
            RestaurantRef restaurant, BigDecimal minSpend) {
    }

    /** type: STAMP_EARNED, STAMP_REVERSED or REWARD_ISSUED. */
    record Activity(UUID id, String type, String restaurantName, Instant occurredAt) {
    }

    record Reward(
            String title, String description, String discountType, BigDecimal discountValue,
            BigDecimal maxDiscount, BigDecimal minSpend) {
    }

    record ProgramCommand(Integer goalVisits, Boolean active, Reward reward) {
    }

    record Program(UUID id, int goalVisits, boolean active, UUID rewardRuleId, Reward reward, Instant updatedAt) {
    }

    record BirthdayRuleCommand(Reward reward, BigDecimal budget, Boolean active) {
    }

    /** usedCount and spent count CONFIRMED redemptions; spent is what Sibang owes restaurants for it. */
    record BirthdayRule(
            UUID id, Reward reward, BigDecimal budget, boolean active, int issuedCount, int usedCount,
            BigDecimal spent) {
    }
}
