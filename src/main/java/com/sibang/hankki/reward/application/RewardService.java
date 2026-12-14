package com.sibang.hankki.reward.application;

import com.sibang.hankki.reward.application.exception.RewardException;
import com.sibang.hankki.reward.application.exception.RewardException.Code;
import com.sibang.hankki.reward.application.port.in.RewardEventUseCase;
import com.sibang.hankki.reward.application.port.in.RewardUseCase;
import com.sibang.hankki.reward.application.port.out.RewardPort;
import com.sibang.hankki.reward.application.port.out.RewardPort.BirthDate;
import com.sibang.hankki.reward.application.port.out.RewardPort.IssuedBirthdayCoupon;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RewardService implements RewardUseCase, RewardEventUseCase {

    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final Duration REWARD_VALIDITY = Duration.ofDays(30);
    static final int BIRTHDAY_DAYS = 7;
    /** No birthday coupon for a birth date set less than this before the birthday. */
    static final Duration BIRTH_DATE_MIN_AGE = Duration.ofDays(30);
    static final int MIN_CUSTOMER_AGE = 13;
    private static final int ACTIVITY_LIMIT = 20;

    private final RewardPort port;
    private final Clock clock;

    public RewardService(RewardPort port, Clock clock) {
        this.port = port;
        this.clock = clock;
    }

    // ------------------------------------------------------------ events

    @Override
    @Transactional
    public void visitCompleted(UUID reservationId, UUID restaurantId, UUID customerId) {
        if (customerId == null) {
            return; // walk-in without an account
        }
        Optional<Program> locked = port.lockProgram(restaurantId);
        if (locked.isEmpty() || !locked.get().active()) {
            return;
        }
        Program program = locked.get();
        Instant now = clock.instant();
        int cycle = port.issuedRewards(program.rewardRuleId(), customerId);
        if (!port.insertStamp(UUID.randomUUID(), program.id(), customerId, reservationId, 1, cycle,
                "COMPLETED:" + reservationId, now)) {
            return; // this visit already earned its stamp
        }
        if (port.cycleStamps(program.id(), customerId, cycle) >= program.goalVisits()) {
            port.issueCoupon(UUID.randomUUID(), program.rewardRuleId(), customerId, now, now.plus(REWARD_VALIDITY),
                    "STAMP:" + program.id() + ":" + customerId + ":" + cycle, now);
        }
    }

    @Override
    @Transactional
    public void issueBirthdayCouponIfDue(UUID customerId) {
        Optional<BirthDate> birthDate = port.findBirthDate(customerId);
        if (birthDate.isEmpty() || birthDate.get().date() == null) {
            return;
        }
        Instant now = clock.instant();
        int thisYear = now.atZone(ZONE).getYear();
        // A window that starts in late December is still open in early January, so check last year's too.
        for (int year = thisYear - 1; year <= thisYear; year++) {
            Instant start = birthdayStart(birthDate.get().date(), year);
            Instant end = start.atZone(ZONE).plusDays(BIRTHDAY_DAYS).toInstant();
            boolean open = !now.isBefore(start) && now.isBefore(end);
            boolean setInTime = !birthDate.get().setAt().isAfter(start.minus(BIRTH_DATE_MIN_AGE));
            if (open && setInTime) {
                int issueYear = year;
                port.findActiveBirthdayRuleId().ifPresent(rule -> port.issueCoupon(UUID.randomUUID(), rule,
                        customerId, start, end, "BIRTHDAY:" + customerId + ":" + issueYear, now));
            }
        }
    }

    /** 00:00 in Vietnam on the birthday of that year; 29 Feb becomes 28 Feb in other years (LocalDate.withYear). */
    static Instant birthdayStart(LocalDate birthDate, int year) {
        return birthDate.withYear(year).atStartOfDay(ZONE).toInstant();
    }

    // ------------------------------------------------------------ customer

    @Override
    @Transactional
    public RewardsSummary summary(UUID customerId) {
        issueBirthdayCouponIfDue(customerId);
        Instant now = clock.instant();
        BirthdayReward birthday = port.latestBirthdayCoupon(customerId, now.minus(Duration.ofDays(365)))
                .map(coupon -> birthdayReward(coupon, now)).orElse(null);
        return new RewardsSummary(port.findBirthDate(customerId).map(BirthDate::date).orElse(null),
                port.stampCards(customerId), birthday, port.recentActivity(customerId, ACTIVITY_LIMIT));
    }

    private static BirthdayReward birthdayReward(IssuedBirthdayCoupon coupon, Instant now) {
        String status = coupon.used() ? "USED"
                : !coupon.ruleActive() || !now.isBefore(coupon.validUntil()) ? "EXPIRED" : "AVAILABLE";
        return new BirthdayReward(coupon.couponId(), coupon.title(), status, coupon.validFrom(), coupon.validUntil(),
                null, coupon.minSpend());
    }

    @Override
    @Transactional
    public void setBirthDate(UUID customerId, LocalDate birthDate) {
        validateBirthDate(birthDate);
        if (port.findBirthDate(customerId).isEmpty()) {
            throw new RewardException(Code.REWARD_NOT_FOUND, "Customer not found");
        }
        if (!port.setBirthDateOnce(customerId, birthDate, clock.instant())) {
            throw new RewardException(Code.REWARD_BIRTH_DATE_LOCKED,
                    "The birth date is already set; contact support to change it");
        }
    }

    @Override
    @Transactional
    public void adminSetBirthDate(UUID customerId, LocalDate birthDate) {
        validateBirthDate(birthDate);
        if (!port.overwriteBirthDate(customerId, birthDate, clock.instant())) {
            throw new RewardException(Code.REWARD_NOT_FOUND, "Customer not found");
        }
    }

    private void validateBirthDate(LocalDate birthDate) {
        LocalDate today = clock.instant().atZone(ZONE).toLocalDate();
        if (birthDate == null || birthDate.plusYears(MIN_CUSTOMER_AGE).isAfter(today)
                || birthDate.isBefore(today.minusYears(120))) {
            throw invalid("birthDate is required, and the customer must be at least " + MIN_CUSTOMER_AGE);
        }
    }

    // ------------------------------------------------------------ owner program

    @Override
    @Transactional(readOnly = true)
    public Program program(UUID restaurantId) {
        return port.findProgram(restaurantId).orElse(null);
    }

    @Override
    @Transactional
    public Program saveProgram(UUID restaurantId, UUID actorUserId, ProgramCommand command) {
        if (command == null || command.goalVisits() == null || command.goalVisits() < 2 || command.goalVisits() > 20) {
            throw invalid("goalVisits must be between 2 and 20");
        }
        Reward reward = validated(command.reward());
        boolean active = command.active() == null || command.active();
        Instant now = clock.instant();
        Optional<Program> current = port.lockProgram(restaurantId);
        if (current.isPresent()) {
            port.updateTemplateRule(current.get().rewardRuleId(), reward, null, true, now);
            port.updateProgram(current.get().id(), command.goalVisits(), active, now);
        } else {
            UUID ruleId = UUID.randomUUID();
            port.insertTemplateRule(ruleId, "STAMP_REWARD", restaurantId, reward, null, true, actorUserId, now);
            port.insertProgram(UUID.randomUUID(), restaurantId, command.goalVisits(), active, ruleId, now);
        }
        return port.findProgram(restaurantId).orElseThrow();
    }

    // ------------------------------------------------------------ admin birthday coupon

    @Override
    @Transactional(readOnly = true)
    public BirthdayRule birthdayRule() {
        return port.findBirthdayRule().orElse(null);
    }

    @Override
    @Transactional
    public BirthdayRule saveBirthdayRule(UUID actorUserId, BirthdayRuleCommand command) {
        if (command == null) {
            throw invalid("Request body is required");
        }
        Reward reward = validated(command.reward());
        BigDecimal budget = command.budget();
        if (budget != null && (budget.signum() <= 0 || !wholeVnd(budget))) {
            throw invalid("budget must be a positive whole VND amount");
        }
        boolean active = command.active() == null || command.active();
        Instant now = clock.instant();
        Optional<BirthdayRule> current = port.findBirthdayRule();
        if (current.isPresent()) {
            port.updateTemplateRule(current.get().id(), reward, budget, active, now);
        } else {
            port.insertTemplateRule(UUID.randomUUID(), "BIRTHDAY", null, reward, budget, active, actorUserId, now);
        }
        return port.findBirthdayRule().orElseThrow();
    }

    // ------------------------------------------------------------ validation

    private static Reward validated(Reward reward) {
        if (reward == null) {
            throw invalid("reward is required");
        }
        String type = reward.discountType();
        if (!"AMOUNT".equals(type) && !"PERCENT".equals(type)) {
            throw invalid("discountType must be AMOUNT or PERCENT");
        }
        BigDecimal value = reward.discountValue();
        if (value == null || value.signum() <= 0 || !wholeVnd(value)
                || ("PERCENT".equals(type) && value.compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw invalid("discountValue must be a positive whole number (1-100 for PERCENT)");
        }
        if (reward.maxDiscount() != null && (!"PERCENT".equals(type)
                || reward.maxDiscount().signum() <= 0 || !wholeVnd(reward.maxDiscount()))) {
            throw invalid("maxDiscount is a positive whole VND cap, for PERCENT rewards only");
        }
        if (reward.minSpend() != null && (reward.minSpend().signum() <= 0 || !wholeVnd(reward.minSpend()))) {
            throw invalid("minSpend must be a positive whole VND amount");
        }
        String title = reward.title() == null ? "" : reward.title().strip();
        if (title.isEmpty() || title.length() > 120) {
            throw invalid("title is required and must be at most 120 characters");
        }
        String description = reward.description() == null || reward.description().isBlank() ? null
                : reward.description().strip();
        if (description != null && description.length() > 2000) {
            throw invalid("description must be at most 2000 characters");
        }
        return new Reward(title, description, type, value, reward.maxDiscount(), reward.minSpend());
    }

    private static boolean wholeVnd(BigDecimal amount) {
        return amount.stripTrailingZeros().scale() <= 0;
    }

    private static RewardException invalid(String message) {
        return new RewardException(Code.REWARD_INVALID_REQUEST, message);
    }
}
