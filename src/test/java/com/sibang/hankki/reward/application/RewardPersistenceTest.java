package com.sibang.hankki.reward.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.WalletCoupon;
import com.sibang.hankki.coupon.domain.model.CouponStatus;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase;
import com.sibang.hankki.restaurant.adapter.out.persistence.entity.RestaurantBookingSettings;
import com.sibang.hankki.restaurant.adapter.out.persistence.repository.RestaurantBookingSettingsRepository;
import com.sibang.hankki.restaurant.domain.model.ConfirmationMode;
import com.sibang.hankki.reward.application.exception.RewardException;
import com.sibang.hankki.reward.application.port.in.RewardUseCase;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.BirthdayRuleCommand;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.ProgramCommand;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Reward;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.RewardsSummary;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

/** Real commits through the reservation and coupon flows; every fixture is deleted afterwards. */
@SpringBootTest
@DirtiesContext
@Import(RewardPersistenceTest.ClockConfiguration.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class RewardPersistenceTest {

    // 10:00 on 14 Dec 2026 in Ho Chi Minh City (UTC+7).
    private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");
    private static final MutableClock CLOCK = new MutableClock();
    private static final Reward DESSERT = new Reward("Free dessert", null, "AMOUNT", new BigDecimal("50000"), null,
            null);

    @Autowired private RewardUseCase rewards;
    @Autowired private CouponUseCase coupons;
    @Autowired private OwnerReservationCommandUseCase ownerReservations;
    @Autowired private RestaurantBookingSettingsRepository bookingSettings;
    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> restaurants = new ArrayList<>();
    private final List<UUID> users = new ArrayList<>();
    private int slotOffset;

    @BeforeEach
    void setUp() {
        CLOCK.now = NOW;
    }

    @AfterEach
    void cleanUp() {
        UUID[] userIds = users.toArray(UUID[]::new);
        UUID[] restaurantIds = restaurants.toArray(UUID[]::new);
        jdbc.update("delete from reward_stamps where user_id = any(?)", (Object) userIds);
        jdbc.update("delete from coupon_redemptions where issued_coupon_id in "
                + "(select id from issued_coupons where user_id = any(?))", (Object) userIds);
        jdbc.update("delete from issued_coupons where user_id = any(?)", (Object) userIds);
        jdbc.update("delete from reward_programs where restaurant_id = any(?)", (Object) restaurantIds);
        jdbc.update("delete from coupon_rules where restaurant_id = any(?)", (Object) restaurantIds);
        jdbc.update("delete from coupon_rules where kind = 'BIRTHDAY' and created_by = any(?)", (Object) userIds);
        for (UUID restaurant : restaurants) {
            String reservationsOf = "(select id from reservations where restaurant_id = ?)";
            jdbc.update("delete from reservation_events where reservation_id in " + reservationsOf, restaurant);
            jdbc.update("delete from reservations where restaurant_id = ?", restaurant);
            jdbc.update("delete from booking_slots where restaurant_id = ?", restaurant);
            jdbc.update("delete from restaurant_booking_settings where restaurant_id = ?", restaurant);
            jdbc.update("delete from restaurant_service_settings where restaurant_id = ?", restaurant);
        }
        users.forEach(user -> jdbc.update("delete from users where id = ?", user));
        restaurants.forEach(restaurant -> jdbc.update("delete from restaurants where id = ?", restaurant));
    }

    @Test
    void completedVisitsEarnStampsAndTheGoalIssuesARewardThatWorksLikeACoupon() {
        Venue venue = venue();
        rewards.saveProgram(venue.id, venue.owner, new ProgramCommand(2, true, DESSERT));
        UUID customer = customer();

        UUID first = completedVisit(venue, customer);
        ownerReservations.complete(first, venue.id, venue.staff); // repeated: no second stamp
        assertThat(card(customer).stamps()).isEqualTo(1);
        assertThat(walletRewards(customer)).isEmpty();

        completedVisit(venue, customer);
        assertThat(card(customer).stamps()).isZero(); // the second visit reached the goal; a new cycle started
        List<WalletCoupon> issued = walletRewards(customer);
        assertThat(issued).hasSize(1);
        assertThat(issued.get(0).status()).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(issued.get(0).coupon().rule().validUntil()).isEqualTo(NOW.plusSeconds(30L * 86400));

        // Not listed on the restaurant page, not claimable, and not in the owner's coupon list.
        assertThat(coupons.restaurantCoupons(venue.slug, customer)).isEmpty();
        assertThat(coupons.restaurantRules(venue.id)).isEmpty();

        // The reward is used through the normal coupon flow.
        UUID next = reservation(venue, customer);
        coupons.attach(next, customer, issued.get(0).coupon().id());
        ownerReservations.checkIn(next, venue.id, venue.owner);
        assertThat(coupons.confirm(next, venue.id, venue.staff, new BigDecimal("300000")).discountAmount())
                .isEqualByComparingTo("50000");

        completedVisit(venue, customer);
        completedVisit(venue, customer);
        assertThat(walletRewards(customer)).hasSize(2); // second cycle, second reward
        RewardsSummary summary = rewards.summary(customer);
        assertThat(summary.recentActivity()).extracting(RewardUseCase.Activity::type)
                .contains("STAMP_EARNED", "REWARD_ISSUED");
    }

    @Test
    void walkInsAndInactiveProgramsEarnNothing() {
        Venue venue = venue();
        UUID customer = customer();
        completedVisit(venue, customer); // no program yet
        rewards.saveProgram(venue.id, venue.owner, new ProgramCommand(3, false, DESSERT));
        completedVisit(venue, customer); // program off
        assertThat(rewards.summary(customer).stampCards()).isEmpty();
    }

    @Test
    void birthdayCouponIsIssuedOncePerYearAndCountsInTheSettlement() {
        Venue venue = venue();
        jdbc.update("insert into restaurant_service_settings (restaurant_id, platform_coupons_enabled) values (?, true) "
                + "on conflict (restaurant_id) do update set platform_coupons_enabled = true", venue.id);
        UUID admin = customer(); // created_by only, for the clean-up
        rewards.saveBirthdayRule(admin, new BirthdayRuleCommand(DESSERT, new BigDecimal("1000000"), true));
        UUID customer = customer();

        CLOCK.now = Instant.parse("2026-11-01T03:00:00Z");
        rewards.setBirthDate(customer, LocalDate.of(1990, 12, 15));
        assertThatThrownBy(() -> rewards.setBirthDate(customer, LocalDate.of(1990, 12, 16)))
                .isInstanceOfSatisfying(RewardException.class,
                        e -> assertThat(e.code()).isEqualTo(RewardException.Code.REWARD_BIRTH_DATE_LOCKED));
        assertThat(rewards.summary(customer).birthdayReward()).isNull();

        CLOCK.now = NOW; // the day before the birthday in Vietnam
        assertThat(rewards.summary(customer).birthdayReward()).isNull();

        CLOCK.now = Instant.parse("2026-12-15T02:00:00Z");
        RewardUseCase.BirthdayReward birthday = rewards.summary(customer).birthdayReward();
        assertThat(birthday.status()).isEqualTo("AVAILABLE");
        assertThat(birthday.validUntil()).isEqualTo(Instant.parse("2026-12-21T17:00:00Z"));
        rewards.summary(customer);
        coupons.customerCoupons(customer);
        assertThat(jdbc.queryForObject("select count(*) from issued_coupons ic join coupon_rules r on r.id = ic.rule_id "
                + "where ic.user_id = ? and r.kind = 'BIRTHDAY'", Integer.class, customer)).isEqualTo(1);

        UUID reservation = reservation(venue, customer);
        coupons.attach(reservation, customer, birthday.couponId());
        ownerReservations.checkIn(reservation, venue.id, venue.owner);
        coupons.confirm(reservation, venue.id, venue.staff, new BigDecimal("200000"));
        assertThat(coupons.settlement(YearMonth.of(2026, 12).toString()).restaurants())
                .anySatisfy(row -> assertThat(row.restaurantId()).isEqualTo(venue.id));
        assertThat(rewards.summary(customer).birthdayReward().status()).isEqualTo("USED");
        RewardUseCase.BirthdayRule stats = rewards.birthdayRule();
        assertThat(stats.usedCount()).isEqualTo(1);
        assertThat(stats.spent()).isEqualByComparingTo("50000");
    }

    // ---------------------------------------------------------------- fixtures

    private RewardUseCase.StampCard card(UUID customer) {
        return rewards.summary(customer).stampCards().get(0);
    }

    private List<WalletCoupon> walletRewards(UUID customer) {
        return coupons.customerCoupons(customer).stream()
                .filter(wallet -> "Free dessert".equals(wallet.coupon().rule().title())).toList();
    }

    private UUID completedVisit(Venue venue, UUID customer) {
        UUID reservation = reservation(venue, customer);
        ownerReservations.checkIn(reservation, venue.id, venue.owner);
        ownerReservations.seat(reservation, venue.id, venue.staff);
        ownerReservations.complete(reservation, venue.id, venue.staff);
        return reservation;
    }

    private Venue venue() {
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID staff = UUID.randomUUID();
        String slug = "reward-test-" + id;
        jdbc.update("""
                insert into restaurants (id, slug, name, city_slug, approval_status, timezone)
                values (?, ?, 'Reward Test', 'ho-chi-minh-city', 'ACTIVE', 'Asia/Ho_Chi_Minh')
                """, id, slug);
        restaurants.add(id);
        restaurantUser(owner, "OWNER", id);
        restaurantUser(staff, "STAFF", id);
        bookingSettings.saveAndFlush(new RestaurantBookingSettings(
                id, 20, (short) 60, (short) 90, (short) 10, 30, ConfirmationMode.AUTO, null,
                (short) 30, (short) 1, (short) 10, (short) 11, 120, 15));
        return new Venue(id, slug, owner, staff);
    }

    private void restaurantUser(UUID id, String role, UUID restaurantId) {
        jdbc.update("""
                insert into users (id, userid, password_hash, name, role, status, restaurant_id)
                values (?, ?, 'unused', 'Reward Staff', ?, 'ACTIVE', ?)
                """, id, "rw-" + id.toString().substring(0, 24), role, restaurantId);
        users.add(id);
    }

    private UUID customer() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users (id, userid, password_hash, name, phone, role, status)
                values (?, ?, 'unused', 'Reward Guest', '0901111111', 'CUSTOMER', 'ACTIVE')
                """, id, "rw-" + id.toString().substring(0, 24));
        users.add(id);
        return id;
    }

    /** A CONFIRMED, EXPECTED reservation on its own slot, a few days after the clock. */
    private UUID reservation(Venue venue, UUID customer) {
        Instant startsAt = CLOCK.now.plusSeconds(3L * 86400 + 3600L * slotOffset++);
        UUID slot = UUID.randomUUID();
        jdbc.update("""
                insert into booking_slots (id, restaurant_id, starts_at, ends_at, capacity_total, capacity_reserved)
                values (?, ?, ?, ?, 10, 2)
                """, slot, venue.id, Timestamp.from(startsAt), Timestamp.from(startsAt.plusSeconds(5400)));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into reservations (id, reference, idempotency_key, request_fingerprint, restaurant_id,
                    booking_slot_id, customer_id, customer_name, customer_phone, starts_at, ends_at, party_size,
                    status, visit_status)
                values (?, ?, ?, 'fp', ?, ?, ?, 'Reward Guest', '0901111111', ?, ?, 2, 'CONFIRMED', 'EXPECTED')
                """, id, "RW" + id.toString().substring(0, 20), id.toString(), venue.id, slot, customer,
                Timestamp.from(startsAt), Timestamp.from(startsAt.plusSeconds(5400)));
        return id;
    }

    private record Venue(UUID id, String slug, UUID owner, UUID staff) {
    }

    static final class MutableClock extends Clock {
        volatile Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class ClockConfiguration {

        @Bean
        @Primary
        Clock rewardTestClock() {
            return CLOCK;
        }
    }
}
