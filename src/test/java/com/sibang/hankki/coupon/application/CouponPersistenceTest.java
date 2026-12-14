package com.sibang.hankki.coupon.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sibang.hankki.coupon.application.exception.CouponException;
import com.sibang.hankki.coupon.application.exception.CouponException.Code;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.RuleCommand;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.SettlementRow;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase;
import com.sibang.hankki.coupon.domain.model.CouponStatus;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase;
import com.sibang.hankki.reservation.application.port.out.ReservationPersistencePort;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.restaurant.adapter.out.persistence.entity.RestaurantBookingSettings;
import com.sibang.hankki.restaurant.adapter.out.persistence.repository.RestaurantBookingSettingsRepository;
import com.sibang.hankki.restaurant.domain.model.ConfirmationMode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

/** Not @Transactional: the concurrency tests need real commits, so every fixture is deleted afterwards. */
@SpringBootTest
@DirtiesContext
@Import(CouponPersistenceTest.ClockConfiguration.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class CouponPersistenceTest {

    // 10:00 on 9 Dec 2026 in Ho Chi Minh City (UTC+7).
    private static final Instant NOW = Instant.parse("2026-12-09T03:00:00Z");
    private static final Instant VALID_FROM = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant VALID_UNTIL = Instant.parse("2027-01-01T00:00:00Z");
    private static final MutableClock CLOCK = new MutableClock();

    @Autowired private CouponUseCase coupons;
    @Autowired private ReservationCouponUseCase reservationCoupons;
    @Autowired private OwnerReservationCommandUseCase ownerReservations;
    @Autowired private ReservationPersistencePort reservations;
    @Autowired private RestaurantBookingSettingsRepository bookingSettings;
    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> restaurants = new ArrayList<>();
    private final List<UUID> users = new ArrayList<>();
    private final List<UUID> platformRules = new ArrayList<>();
    private int slotOffset;

    @BeforeEach
    void setUp() {
        CLOCK.now = NOW;
    }

    @AfterEach
    void cleanUp() {
        String rulesOf = "(select id from coupon_rules where restaurant_id = any(?) or id = any(?))";
        UUID[] restaurantIds = restaurants.toArray(UUID[]::new);
        UUID[] platformIds = platformRules.toArray(UUID[]::new);
        jdbc.update("delete from coupon_redemptions where issued_coupon_id in (select id from issued_coupons "
                + "where rule_id in " + rulesOf + ")", restaurantIds, platformIds);
        jdbc.update("delete from issued_coupons where rule_id in " + rulesOf, restaurantIds, platformIds);
        // Wallet loads also issue any live platform coupon already in the database to the test customers.
        jdbc.update("delete from issued_coupons where user_id = any(?)", (Object) users.toArray(UUID[]::new));
        jdbc.update("delete from coupon_rules where id in " + rulesOf, restaurantIds, platformIds);
        for (UUID restaurant : restaurants) {
            String reservationsOf = "(select id from reservations where restaurant_id = ?)";
            jdbc.update("delete from reservation_events where reservation_id in " + reservationsOf, restaurant);
            jdbc.update("delete from reservation_proposals where reservation_id in " + reservationsOf, restaurant);
            jdbc.update("delete from reservations where restaurant_id = ?", restaurant);
            jdbc.update("delete from booking_slots where restaurant_id = ?", restaurant);
            jdbc.update("delete from restaurant_booking_settings where restaurant_id = ?", restaurant);
            jdbc.update("delete from restaurant_service_settings where restaurant_id = ?", restaurant);
        }
        users.forEach(user -> jdbc.update("delete from users where id = ?", user));
        restaurants.forEach(restaurant -> jdbc.update("delete from restaurants where id = ?", restaurant));
    }

    // ---------------------------------------------------------------- claim

    @Test
    void claimLimitHoldsUnderConcurrency() throws Exception {
        Venue venue = venue(false);
        UUID rule = restaurantRule(venue, amount("20000", null, 3));
        List<UUID> customers = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            customers.add(customer());
        }

        List<Object> results = concurrently(customers.stream()
                .<Callable<Object>>map(customer -> () -> coupons.claim(rule, customer)).toList());

        assertThat(results.stream().filter(CouponUseCase.WalletCoupon.class::isInstance)).hasSize(3);
        assertThat(results.stream().filter(CouponException.class::isInstance).map(e -> ((CouponException) e).code()))
                .hasSize(5).containsOnly(Code.COUPON_SOLD_OUT);
        assertThat(jdbc.queryForObject("select issued_count from coupon_rules where id = ?", Integer.class, rule))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from issued_coupons where rule_id = ?", Integer.class, rule))
                .isEqualTo(3);
    }

    @Test
    void secondClaimAndExpiredOrInactiveRulesAreRejected() {
        Venue venue = venue(false);
        UUID rule = restaurantRule(venue, amount("20000", null, null));
        UUID customer = customer();

        CouponUseCase.WalletCoupon claimed = coupons.claim(rule, customer);
        assertThat(claimed.status()).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(claimed.coupon().restaurant().slug()).isEqualTo(venue.slug);
        assertCode(() -> coupons.claim(rule, customer), Code.COUPON_ALREADY_CLAIMED);

        coupons.updateRestaurantRule(rule, venue.id, inactive(amount("20000", null, null)));
        assertCode(() -> coupons.claim(rule, customer()), Code.COUPON_EXPIRED);
        assertThat(coupons.customerCoupon(claimed.coupon().id(), customer).status()).isEqualTo(CouponStatus.EXPIRED);

        UUID later = restaurantRule(venue, amount("20000", null, null));
        CLOCK.now = VALID_UNTIL;
        assertCode(() -> coupons.claim(later, customer), Code.COUPON_EXPIRED);
        assertThat(jdbc.queryForObject("select issued_count from coupon_rules where id = ?", Integer.class, later))
                .isZero();
        assertThat(coupons.restaurantCoupons(venue.slug, customer)).isEmpty();
    }

    @Test
    void platformCouponsReachTheWalletWithoutAClaimUpToTheIssueLimit() {
        UUID rule = platformRule(amount("30000", null, 2), null);
        UUID first = customer();
        UUID second = customer();
        UUID third = customer();

        assertThat(walletRules(first)).contains(rule);
        assertThat(walletRules(first)).containsOnlyOnce(rule);
        assertThat(walletRules(second)).contains(rule);
        assertThat(walletRules(third)).doesNotContain(rule);
        assertCode(() -> coupons.claim(rule, first), Code.COUPON_ALREADY_CLAIMED);
        assertThat(jdbc.queryForObject("select issued_count from coupon_rules where id = ?", Integer.class, rule))
                .isEqualTo(2);
    }

    // ---------------------------------------------------------------- attach

    @Test
    void attachChecksRestaurantOptInOwnershipAndState() {
        Venue venue = venue(false);
        Venue other = venue(false);
        UUID customer = customer();
        UUID stranger = customer();
        UUID reservation = reservation(venue, customer);
        UUID otherRestaurantCoupon = claim(restaurantRule(other, amount("20000", null, null)), customer);
        UUID platformCoupon = claim(platformRule(amount("20000", null, null), null), customer);
        UUID strangersCoupon = claim(restaurantRule(venue, amount("20000", null, null)), stranger);

        assertCode(() -> coupons.attach(reservation, customer, otherRestaurantCoupon), Code.COUPON_NOT_APPLICABLE);
        assertCode(() -> coupons.attach(reservation, customer, platformCoupon), Code.COUPON_NOT_APPLICABLE);
        assertCode(() -> coupons.attach(reservation, stranger, strangersCoupon), Code.COUPON_RESERVATION_NOT_FOUND);
        assertCode(() -> coupons.attach(reservation, customer, strangersCoupon), Code.COUPON_NOT_FOUND);

        optIn(venue);
        assertThat(coupons.attach(reservation, customer, platformCoupon).status()).isEqualTo(RedemptionStatus.APPLIED);
        assertThat(coupons.restaurantCoupons(venue.slug, customer))
                .anySatisfy(coupon -> assertThat(coupon.claimed()).isTrue());

        ownerReservations.checkIn(reservation, venue.id, venue.owner);
        assertCode(() -> coupons.detach(reservation, customer), Code.COUPON_RESERVATION_STATE);
        assertCode(() -> coupons.attach(reservation, customer, claim(restaurantRule(venue, amount("1000", null, null)),
                customer)), Code.COUPON_RESERVATION_STATE);
    }

    @Test
    void attachingReplacesTheCurrentCoupon() {
        Venue venue = venue(false);
        UUID customer = customer();
        UUID first = reservation(venue, customer);
        UUID second = reservation(venue, customer);
        UUID x = claim(restaurantRule(venue, amount("10000", null, null)), customer);
        UUID y = claim(restaurantRule(venue, amount("20000", null, null)), customer);

        coupons.attach(first, customer, x);
        assertThat(coupons.attach(first, customer, x).couponId()).isEqualTo(x); // idempotent
        assertThat(coupons.attach(first, customer, y).couponId()).isEqualTo(y);
        assertThat(status(x, customer)).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(status(y, customer)).isEqualTo(CouponStatus.APPLIED);
        assertThat(coupons.customerCoupon(y, customer).coupon().reservationId()).isEqualTo(first);
        assertCode(() -> coupons.attach(second, customer, y), Code.COUPON_NOT_AVAILABLE);

        coupons.detach(first, customer);
        assertThat(reservationCoupons.find(first)).isEmpty();
        assertThat(coupons.attach(second, customer, y).couponId()).isEqualTo(y);
    }

    // ---------------------------------------------------------------- automatic release

    @Test
    void cancelNoShowAndRescheduleReleaseTheCoupon() {
        Venue venue = venue(false);
        UUID customer = customer();
        UUID coupon = claim(restaurantRule(venue, amount("20000", null, null)), customer);

        UUID cancelled = reservation(venue, customer);
        coupons.attach(cancelled, customer, coupon);
        ownerReservations.cancel(cancelled, venue.id, venue.owner, "Kitchen closed");
        assertThat(status(coupon, customer)).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(releaseReason(cancelled)).isEqualTo("RESERVATION_CANCELLED");

        UUID noShow = reservation(venue, customer);
        coupons.attach(noShow, customer, coupon);
        CLOCK.now = startsAt(noShow).plusSeconds(3600);
        ownerReservations.markNoShow(noShow, venue.id, venue.owner);
        assertThat(status(coupon, customer)).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(releaseReason(noShow)).isEqualTo("RESERVATION_NO_SHOW");

        UUID moved = reservation(venue, customer);
        coupons.attach(moved, customer, coupon);
        Reservation current = reservations.findById(moved).orElseThrow();
        reservations.save(movedTo(current, slot(venue, current.startsAt().plusSeconds(86_400))));
        assertThat(status(coupon, customer)).as("still inside the window").isEqualTo(CouponStatus.APPLIED);
        current = reservations.findById(moved).orElseThrow();
        reservations.save(movedTo(current, slot(venue, VALID_UNTIL.plusSeconds(86_400))));
        assertThat(status(coupon, customer)).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(releaseReason(moved)).isEqualTo("RESCHEDULED_OUTSIDE_VALIDITY");

        assertThat(coupons.attach(reservation(venue, customer), customer, coupon).status())
                .isEqualTo(RedemptionStatus.APPLIED);
    }

    // ---------------------------------------------------------------- confirm

    @Test
    void confirmChecksStateMinSpendAndComputesTheDiscountOnce() {
        Venue venue = venue(false);
        UUID customer = customer();
        UUID reservation = reservation(venue, customer);
        UUID coupon = claim(restaurantRule(venue, percent("10", "30000", "100000", null)), customer);
        coupons.attach(reservation, customer, coupon);

        assertCode(() -> confirm(venue, reservation, "123456"), Code.COUPON_RESERVATION_STATE);
        ownerReservations.checkIn(reservation, venue.id, venue.owner);
        assertCode(() -> confirm(venue, reservation, "99999"), Code.COUPON_MIN_SPEND);
        assertCode(() -> coupons.confirm(reservation, venue(false).id, venue.owner, new BigDecimal("123456")),
                Code.COUPON_RESERVATION_NOT_FOUND);

        var confirmed = confirm(venue, reservation, "123456");
        assertThat(confirmed.status()).isEqualTo(RedemptionStatus.CONFIRMED);
        assertThat(confirmed.discountAmount()).isEqualByComparingTo("12345");
        assertCode(() -> confirm(venue, reservation, "123456"), Code.COUPON_ALREADY_USED);
        CouponUseCase.WalletCoupon used = coupons.customerCoupon(coupon, customer);
        assertThat(used.status()).isEqualTo(CouponStatus.USED);
        assertThat(used.coupon().usedAt()).isEqualTo(NOW);

        UUID capped = reservation(venue, customer);
        UUID second = claim(restaurantRule(venue, percent("10", "30000", null, null)), customer);
        coupons.attach(capped, customer, second);
        ownerReservations.checkIn(capped, venue.id, venue.owner);
        assertThat(confirm(venue, capped, "1000000").discountAmount()).isEqualByComparingTo("30000");
    }

    @Test
    void staffRejectionReleasesTheCouponForTheCustomer() {
        Venue venue = venue(false);
        UUID customer = customer();
        UUID reservation = reservation(venue, customer);
        UUID coupon = claim(restaurantRule(venue, amount("20000", null, null)), customer);
        coupons.attach(reservation, customer, coupon);
        ownerReservations.checkIn(reservation, venue.id, venue.owner);

        assertCode(() -> coupons.reject(reservation, venue.id, venue.staff, " "), Code.COUPON_INVALID_REQUEST);
        coupons.reject(reservation, venue.id, venue.staff, "Coupon shown after payment");

        assertThat(status(coupon, customer)).isEqualTo(CouponStatus.AVAILABLE);
        assertThat(releaseReason(reservation)).isEqualTo("Coupon shown after payment");
    }

    @Test
    void platformBudgetHoldsUnderConcurrency() throws Exception {
        Venue venue = venue(true);
        UUID rule = platformRule(amount("50000", null, null), new BigDecimal("120000"));
        List<UUID> reservationIds = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            UUID customer = customer();
            UUID reservation = reservation(venue, customer);
            coupons.attach(reservation, customer, claim(rule, customer));
            ownerReservations.checkIn(reservation, venue.id, venue.owner);
            reservationIds.add(reservation);
        }

        List<Object> results = concurrently(reservationIds.stream()
                .<Callable<Object>>map(id -> () -> confirm(venue, id, "200000")).toList());

        assertThat(results.stream().filter(ReservationCouponUseCase.ReservationCouponView.class::isInstance)).hasSize(2);
        assertThat(results.stream().filter(CouponException.class::isInstance).map(e -> ((CouponException) e).code()))
                .hasSize(2).containsOnly(Code.COUPON_BUDGET_EXCEEDED);
        assertThat(jdbc.queryForObject("""
                select sum(cr.discount_amount) from coupon_redemptions cr
                join issued_coupons ic on ic.id = cr.issued_coupon_id
                where ic.rule_id = ? and cr.status = 'CONFIRMED'
                """, BigDecimal.class, rule)).isEqualByComparingTo("100000");
    }

    // ---------------------------------------------------------------- settlement

    @Test
    void settlementCoversPlatformCouponsOnlyByConfirmationMonthInVietnam() {
        Venue venue = venue(true);
        UUID platform = platformRule(amount("50000", null, null), null);
        UUID own = restaurantRule(venue, amount("30000", null, null));

        CLOCK.now = Instant.parse("2026-12-31T16:30:00Z"); // 23:30 on 31 Dec in Vietnam
        confirmFor(venue, platform, "200000");
        confirmFor(venue, own, "200000");
        CLOCK.now = Instant.parse("2026-12-31T17:30:00Z"); // 00:30 on 1 Jan in Vietnam, still 31 Dec in UTC
        confirmFor(venue, platform, "200000");
        confirmFor(venue, platform, "200000");

        assertThat(row("2026-12", venue)).satisfies(row -> {
            assertThat(row.redemptionCount()).isEqualTo(1);
            assertThat(row.discountTotal()).isEqualByComparingTo("50000");
        });
        assertThat(row("2027-01", venue)).satisfies(row -> {
            assertThat(row.redemptionCount()).isEqualTo(2);
            assertThat(row.discountTotal()).isEqualByComparingTo("100000");
        });
        assertCode(() -> coupons.settlement("2026-13"), Code.COUPON_INVALID_REQUEST);
    }

    // ---------------------------------------------------------------- database guarantees

    @Test
    void partialUniqueIndexesAllowOneActiveRedemptionPerCouponAndPerReservation() {
        Venue venue = venue(false);
        UUID customer = customer();
        UUID first = reservation(venue, customer);
        UUID second = reservation(venue, customer);
        UUID x = claim(restaurantRule(venue, amount("10000", null, null)), customer);
        UUID y = claim(restaurantRule(venue, amount("10000", null, null)), customer);

        redemption(x, first, "RELEASED");
        redemption(x, first, "APPLIED");
        assertThatThrownBy(() -> redemption(x, second, "APPLIED")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> redemption(y, first, "APPLIED")).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("update coupon_redemptions set status = 'RELEASED' where reservation_id = ?", first);
        redemption(y, first, "APPLIED");
        redemption(x, second, "APPLIED");
    }

    // ---------------------------------------------------------------- helpers

    private SettlementRow row(String month, Venue venue) {
        return coupons.settlement(month).restaurants().stream()
                .filter(row -> row.restaurantId().equals(venue.id)).findFirst().orElseThrow();
    }

    private void confirmFor(Venue venue, UUID rule, String bill) {
        UUID customer = customer();
        UUID reservation = reservation(venue, customer);
        coupons.attach(reservation, customer, claim(rule, customer));
        ownerReservations.checkIn(reservation, venue.id, venue.owner);
        confirm(venue, reservation, bill);
    }

    private ReservationCouponUseCase.ReservationCouponView confirm(Venue venue, UUID reservation, String bill) {
        return coupons.confirm(reservation, venue.id, venue.staff, new BigDecimal(bill));
    }

    private UUID claim(UUID rule, UUID customer) {
        return coupons.claim(rule, customer).coupon().id();
    }

    private List<UUID> walletRules(UUID customer) {
        return coupons.customerCoupons(customer).stream().map(wallet -> wallet.coupon().rule().id()).toList();
    }

    private CouponStatus status(UUID coupon, UUID customer) {
        return coupons.customerCoupon(coupon, customer).status();
    }

    private String releaseReason(UUID reservation) {
        return jdbc.queryForObject("""
                select release_reason from coupon_redemptions where reservation_id = ? and status = 'RELEASED'
                order by released_at desc limit 1
                """, String.class, reservation);
    }

    private Instant startsAt(UUID reservation) {
        return reservations.findById(reservation).orElseThrow().startsAt();
    }

    private void redemption(UUID coupon, UUID reservation, String status) {
        jdbc.update("insert into coupon_redemptions (id, issued_coupon_id, reservation_id, status) values (?, ?, ?, ?)",
                UUID.randomUUID(), coupon, reservation, status);
    }

    private UUID restaurantRule(Venue venue, RuleCommand command) {
        return coupons.createRestaurantRule(venue.id, venue.owner, command).id();
    }

    private UUID platformRule(RuleCommand command, BigDecimal budget) {
        UUID id = coupons.createPlatformRule(null, new RuleCommand(command.title(), null, command.discountType(),
                command.discountValue(), command.maxDiscount(), command.minSpend(), command.validFrom(),
                command.validUntil(), command.issueLimit(), budget, null)).id();
        platformRules.add(id);
        return id;
    }

    private static RuleCommand amount(String value, String minSpend, Integer issueLimit) {
        return new RuleCommand("Coupon", null, "AMOUNT", new BigDecimal(value), null,
                minSpend == null ? null : new BigDecimal(minSpend), VALID_FROM, VALID_UNTIL, issueLimit, null, null);
    }

    private static RuleCommand percent(String value, String maxDiscount, String minSpend, Integer issueLimit) {
        return new RuleCommand("Coupon", null, "PERCENT", new BigDecimal(value), new BigDecimal(maxDiscount),
                minSpend == null ? null : new BigDecimal(minSpend), VALID_FROM, VALID_UNTIL, issueLimit, null, null);
    }

    private static RuleCommand inactive(RuleCommand c) {
        return new RuleCommand(c.title(), c.description(), c.discountType(), c.discountValue(), c.maxDiscount(),
                c.minSpend(), c.validFrom(), c.validUntil(), c.issueLimit(), c.budget(), false);
    }

    private static void assertCode(ThrowingCallable call, Code code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CouponException.class,
                error -> assertThat(error.code()).isEqualTo(code));
    }

    /** Runs the tasks at once; each result is the return value or the CouponException thrown. */
    private static List<Object> concurrently(List<Callable<Object>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (CouponException exception) {
                        return exception;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                try {
                    results.add(future.get());
                } catch (ExecutionException exception) {
                    throw new AssertionError(exception.getCause());
                }
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Venue venue(boolean platformCoupons) {
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID staff = UUID.randomUUID();
        String slug = "coupon-test-" + id;
        jdbc.update("""
                insert into restaurants (id, slug, name, city_slug, approval_status, timezone)
                values (?, ?, 'Coupon Test', 'ho-chi-minh-city', 'ACTIVE', 'Asia/Ho_Chi_Minh')
                """, id, slug);
        restaurants.add(id);
        restaurantUser(owner, "OWNER", id);
        restaurantUser(staff, "STAFF", id);
        bookingSettings.saveAndFlush(new RestaurantBookingSettings(
                id, 20, (short) 60, (short) 90, (short) 10, 30, ConfirmationMode.AUTO, null,
                (short) 30, (short) 1, (short) 10, (short) 11, 120, 15));
        Venue venue = new Venue(id, slug, owner, staff);
        if (platformCoupons) {
            optIn(venue);
        }
        return venue;
    }

    private void restaurantUser(UUID id, String role, UUID restaurantId) {
        jdbc.update("""
                insert into users (id, userid, password_hash, name, role, status, restaurant_id)
                values (?, ?, 'unused', 'Coupon Staff', ?, 'ACTIVE', ?)
                """, id, "cp-" + id.toString().substring(0, 24), role, restaurantId);
        users.add(id);
    }

    private void optIn(Venue venue) {
        jdbc.update("""
                insert into restaurant_service_settings (restaurant_id, platform_coupons_enabled) values (?, true)
                on conflict (restaurant_id) do update set platform_coupons_enabled = true
                """, venue.id);
    }

    private UUID customer() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users (id, userid, password_hash, name, phone, role, status)
                values (?, ?, 'unused', 'Coupon Guest', '0901111111', 'CUSTOMER', 'ACTIVE')
                """, id, "cp-" + id.toString().substring(0, 24));
        users.add(id);
        return id;
    }

    /** A CONFIRMED, EXPECTED reservation on its own slot, a few days after NOW. */
    private UUID reservation(Venue venue, UUID customer) {
        Instant startsAt = Instant.parse("2026-12-12T11:00:00Z").plusSeconds(3600L * slotOffset++);
        UUID slot = slot(venue, startsAt).id;
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into reservations (id, reference, idempotency_key, request_fingerprint, restaurant_id,
                    booking_slot_id, customer_id, customer_name, customer_phone, starts_at, ends_at, party_size,
                    status, visit_status)
                values (?, ?, ?, 'fp', ?, ?, ?, 'Coupon Guest', '0901111111', ?, ?, 2, 'CONFIRMED', 'EXPECTED')
                """, id, "CP" + id.toString().substring(0, 20), id.toString(), venue.id, slot, customer,
                Timestamp.from(startsAt), Timestamp.from(startsAt.plusSeconds(5400)));
        return id;
    }

    private Slot slot(Venue venue, Instant startsAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into booking_slots (id, restaurant_id, starts_at, ends_at, capacity_total, capacity_reserved)
                values (?, ?, ?, ?, 10, 2)
                """, id, venue.id, Timestamp.from(startsAt), Timestamp.from(startsAt.plusSeconds(5400)));
        return new Slot(id, startsAt, startsAt.plusSeconds(5400));
    }

    private static Reservation movedTo(Reservation r, Slot slot) {
        return new Reservation(r.id(), r.reference(), r.idempotencyKey(), r.requestFingerprint(), r.restaurantId(),
                slot.id, r.customerId(), r.customerName(), r.customerEmail(), r.customerPhone(), slot.startsAt,
                slot.endsAt, r.partySize(), r.status(), r.capacityOverride(), r.visitStatus(), r.specialRequest(),
                r.preOrderNote(), r.managementTokenHash(), r.checkInTokenHash(), r.checkedInAt(), r.checkedInBy(),
                r.version(), r.createdAt(), r.updatedAt());
    }

    private record Venue(UUID id, String slug, UUID owner, UUID staff) {
    }

    private record Slot(UUID id, Instant startsAt, Instant endsAt) {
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
        Clock couponTestClock() {
            return CLOCK;
        }
    }
}
