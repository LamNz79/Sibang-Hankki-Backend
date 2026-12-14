package com.sibang.hankki.reward.application.port.out;

import com.sibang.hankki.reward.application.port.in.RewardUseCase.Activity;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.BirthdayRule;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Program;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Reward;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.StampCard;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RewardPort {

    // ------------------------------------------------------------ programs and template rules

    Optional<Program> findProgram(UUID restaurantId);

    /** Locks the program row (FOR UPDATE) so stamps of one restaurant are counted one at a time. */
    Optional<Program> lockProgram(UUID restaurantId);

    void insertProgram(UUID id, UUID restaurantId, int goalVisits, boolean active, UUID rewardRuleId, Instant now);

    void updateProgram(UUID id, int goalVisits, boolean active, Instant now);

    /** Inserts a template rule (STAMP_REWARD for a restaurant, BIRTHDAY for the platform) with an open window. */
    void insertTemplateRule(UUID id, String kind, UUID restaurantId, Reward reward, BigDecimal budget, boolean active,
            UUID actorUserId, Instant now);

    void updateTemplateRule(UUID id, Reward reward, BigDecimal budget, boolean active, Instant now);

    Optional<BirthdayRule> findBirthdayRule();

    /** The active BIRTHDAY rule's id. */
    Optional<UUID> findActiveBirthdayRuleId();

    // ------------------------------------------------------------ stamps and issuing

    /** Rewards already issued to the customer by this program, i.e. the current cycle number. */
    int issuedRewards(UUID rewardRuleId, UUID userId);

    /** Sum of the customer's stamp deltas in one cycle. */
    int cycleStamps(UUID programId, UUID userId, int cycle);

    /** false when completion_event_key already exists. */
    boolean insertStamp(UUID id, UUID programId, UUID userId, UUID reservationId, int delta, int cycle,
            String completionEventKey, Instant now);

    /** Issues a template coupon with its own window; false when issue_key already exists. */
    boolean issueCoupon(UUID id, UUID ruleId, UUID userId, Instant validFrom, Instant validUntil, String issueKey,
            Instant now);

    // ------------------------------------------------------------ customer

    /** Customer accounts only. */
    Optional<BirthDate> findBirthDate(UUID customerId);

    /** Sets the birth date only if it is still empty; false otherwise. */
    boolean setBirthDateOnce(UUID customerId, LocalDate birthDate, Instant now);

    /** false when the customer does not exist. Keeps birth_date_set_at once set. */
    boolean overwriteBirthDate(UUID customerId, LocalDate birthDate, Instant now);

    /** Programs the customer has stamps with, newest activity first. */
    List<StampCard> stampCards(UUID customerId);

    /** The newest birthday coupon issued since the given instant. */
    Optional<IssuedBirthdayCoupon> latestBirthdayCoupon(UUID customerId, Instant issuedSince);

    List<Activity> recentActivity(UUID customerId, int limit);

    record BirthDate(LocalDate date, Instant setAt) {
    }

    record IssuedBirthdayCoupon(
            UUID couponId, String title, boolean ruleActive, boolean used, Instant validFrom, Instant validUntil,
            BigDecimal minSpend) {
    }
}
