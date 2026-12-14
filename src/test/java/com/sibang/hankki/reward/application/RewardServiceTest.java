package com.sibang.hankki.reward.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sibang.hankki.reward.application.exception.RewardException;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Program;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.ProgramCommand;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Reward;
import com.sibang.hankki.reward.application.port.out.RewardPort;
import com.sibang.hankki.reward.application.port.out.RewardPort.BirthDate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RewardServiceTest {

    private static final UUID RESTAURANT = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID RESERVATION = UUID.randomUUID();
    private static final UUID BIRTHDAY_RULE = UUID.randomUUID();
    private static final Reward REWARD = new Reward("Free dessert", null, "AMOUNT", new BigDecimal("50000"), null, null);
    private static final Program PROGRAM =
            new Program(UUID.randomUUID(), 3, true, UUID.randomUUID(), REWARD, Instant.EPOCH);

    @Mock
    private RewardPort port;

    private RewardService at(String instant) {
        return new RewardService(port, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    @Test
    void walkInsAndRestaurantsWithoutAnActiveProgramEarnNothing() {
        at("2026-12-14T03:00:00Z").visitCompleted(RESERVATION, RESTAURANT, null);
        verifyNoInteractions(port);

        given(port.lockProgram(RESTAURANT)).willReturn(Optional.of(
                new Program(PROGRAM.id(), 3, false, PROGRAM.rewardRuleId(), REWARD, Instant.EPOCH)));
        at("2026-12-14T03:00:00Z").visitCompleted(RESERVATION, RESTAURANT, CUSTOMER);
        verify(port, never()).insertStamp(any(), any(), any(), any(), anyInt(), anyInt(), anyString(), any());
    }

    @Test
    void theStampThatReachesTheGoalIssuesA30DayRewardForThatCycle() {
        given(port.lockProgram(RESTAURANT)).willReturn(Optional.of(PROGRAM));
        given(port.issuedRewards(PROGRAM.rewardRuleId(), CUSTOMER)).willReturn(2);
        given(port.insertStamp(any(), eq(PROGRAM.id()), eq(CUSTOMER), eq(RESERVATION), eq(1), eq(2),
                eq("COMPLETED:" + RESERVATION), any())).willReturn(true);
        given(port.cycleStamps(PROGRAM.id(), CUSTOMER, 2)).willReturn(3);

        at("2026-12-14T03:00:00Z").visitCompleted(RESERVATION, RESTAURANT, CUSTOMER);

        verify(port).issueCoupon(any(), eq(PROGRAM.rewardRuleId()), eq(CUSTOMER),
                eq(Instant.parse("2026-12-14T03:00:00Z")), eq(Instant.parse("2027-01-13T03:00:00Z")),
                eq("STAMP:" + PROGRAM.id() + ":" + CUSTOMER + ":2"), any());
    }

    @Test
    void aRepeatedCompletionEarnsNoStampAndNoReward() {
        given(port.lockProgram(RESTAURANT)).willReturn(Optional.of(PROGRAM));
        given(port.insertStamp(any(), any(), any(), any(), anyInt(), anyInt(), anyString(), any())).willReturn(false);

        at("2026-12-14T03:00:00Z").visitCompleted(RESERVATION, RESTAURANT, CUSTOMER);

        verify(port, never()).issueCoupon(any(), any(), any(), any(), any(), anyString(), any());
    }

    @Test
    void birthdayWindowStartsAtMidnightInVietnamForSevenDays() {
        birthDate(LocalDate.of(1990, 12, 20), "2026-01-01T00:00:00Z");
        given(port.findActiveBirthdayRuleId()).willReturn(Optional.of(BIRTHDAY_RULE));

        at("2026-12-19T16:59:59Z").issueBirthdayCouponIfDue(CUSTOMER); // 23:59:59 on 19 Dec in Vietnam
        verify(port, never()).issueCoupon(any(), any(), any(), any(), any(), anyString(), any());

        at("2026-12-19T17:00:00Z").issueBirthdayCouponIfDue(CUSTOMER);
        verify(port).issueCoupon(any(), eq(BIRTHDAY_RULE), eq(CUSTOMER), eq(Instant.parse("2026-12-19T17:00:00Z")),
                eq(Instant.parse("2026-12-26T17:00:00Z")), eq("BIRTHDAY:" + CUSTOMER + ":2026"), any());
    }

    @Test
    void aLateDecemberBirthdayIsStillIssuedInJanuaryUnderItsOwnYear() {
        birthDate(LocalDate.of(1990, 12, 30), "2026-01-01T00:00:00Z");
        given(port.findActiveBirthdayRuleId()).willReturn(Optional.of(BIRTHDAY_RULE));

        at("2027-01-02T03:00:00Z").issueBirthdayCouponIfDue(CUSTOMER);

        verify(port).issueCoupon(any(), eq(BIRTHDAY_RULE), eq(CUSTOMER), eq(Instant.parse("2026-12-29T17:00:00Z")),
                eq(Instant.parse("2027-01-05T17:00:00Z")), eq("BIRTHDAY:" + CUSTOMER + ":2026"), any());
    }

    @Test
    void aBirthDateSetLessThan30DaysBeforeTheBirthdayGetsNoCoupon() {
        birthDate(LocalDate.of(1990, 12, 20), "2026-11-25T00:00:00Z");

        at("2026-12-20T03:00:00Z").issueBirthdayCouponIfDue(CUSTOMER);

        verify(port, never()).issueCoupon(any(), any(), any(), any(), any(), anyString(), any());
    }

    @Test
    void the29FebruaryBirthdayUses28FebruaryInOtherYears() {
        assertThat(RewardService.birthdayStart(LocalDate.of(2000, 2, 29), 2027))
                .isEqualTo(Instant.parse("2027-02-27T17:00:00Z"));
        assertThat(RewardService.birthdayStart(LocalDate.of(2000, 2, 29), 2028))
                .isEqualTo(Instant.parse("2028-02-28T17:00:00Z"));
    }

    @Test
    void birthDateIsSetOnceAndCustomersMustBeAtLeast13() {
        RewardService service = at("2026-12-14T03:00:00Z");
        assertCode(() -> service.setBirthDate(CUSTOMER, LocalDate.of(2014, 1, 1)),
                RewardException.Code.REWARD_INVALID_REQUEST);
        assertCode(() -> service.setBirthDate(CUSTOMER, null), RewardException.Code.REWARD_INVALID_REQUEST);

        given(port.findBirthDate(CUSTOMER)).willReturn(Optional.of(new BirthDate(LocalDate.of(1990, 1, 1),
                Instant.EPOCH)));
        given(port.setBirthDateOnce(eq(CUSTOMER), any(), any())).willReturn(false);
        assertCode(() -> service.setBirthDate(CUSTOMER, LocalDate.of(1991, 1, 1)),
                RewardException.Code.REWARD_BIRTH_DATE_LOCKED);
    }

    @Test
    void programGoalAndRewardAreValidated() {
        RewardService service = at("2026-12-14T03:00:00Z");
        assertCode(() -> service.saveProgram(RESTAURANT, null, new ProgramCommand(1, true, REWARD)),
                RewardException.Code.REWARD_INVALID_REQUEST);
        assertCode(() -> service.saveProgram(RESTAURANT, null, new ProgramCommand(5, true,
                new Reward("10%", null, "PERCENT", new BigDecimal("120"), null, null))),
                RewardException.Code.REWARD_INVALID_REQUEST);
        assertCode(() -> service.saveProgram(RESTAURANT, null, new ProgramCommand(5, true,
                new Reward(" ", null, "AMOUNT", new BigDecimal("1000"), null, null))),
                RewardException.Code.REWARD_INVALID_REQUEST);
        verifyNoInteractions(port);
    }

    private void birthDate(LocalDate date, String setAt) {
        given(port.findBirthDate(CUSTOMER)).willReturn(Optional.of(new BirthDate(date, Instant.parse(setAt))));
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
            RewardException.Code code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(RewardException.class,
                error -> assertThat(error.code()).isEqualTo(code));
    }
}
