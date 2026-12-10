package com.sibang.hankki.waitlist.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.restaurant.application.port.in.RestaurantServiceSettingsUseCase;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import com.sibang.hankki.waitlist.application.exception.WaitlistException;
import com.sibang.hankki.waitlist.application.exception.WaitlistException.Code;
import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.port.in.MemberTokenUseCase;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase.RegistrationCommand;
import com.sibang.hankki.waitlist.domain.model.WaitlistStatus;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** Not @Transactional: the concurrency test needs real commits, so every fixture is deleted afterwards. */
@SpringBootTest
@DirtiesContext
@Import(WaitlistPersistenceTest.ClockConfiguration.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class WaitlistPersistenceTest {

    // 10:00 in Ho Chi Minh City (UTC+7).
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final MutableClock CLOCK = new MutableClock();

    @Autowired
    private WaitlistUseCase waitlist;

    @Autowired
    private MemberTokenUseCase memberTokens;

    @Autowired
    private RestaurantServiceSettingsUseCase settings;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> restaurants = new ArrayList<>();
    private final List<UUID> users = new ArrayList<>();
    private Venue a;
    private Venue b;

    @BeforeEach
    void setUp() {
        CLOCK.now = NOW;
        a = venue(true);
        b = venue(true);
    }

    @AfterEach
    void cleanUp() {
        for (UUID restaurant : restaurants) {
            jdbc.update("delete from waitlist_events where entry_id in "
                    + "(select id from waitlist_entries where restaurant_id = ?)", restaurant);
            jdbc.update("delete from waitlist_entries where restaurant_id = ?", restaurant);
            jdbc.update("delete from reservation_events where reservation_id in "
                    + "(select id from reservations where restaurant_id = ?)", restaurant);
            jdbc.update("delete from reservations where restaurant_id = ?", restaurant);
            jdbc.update("delete from booking_slots where restaurant_id = ?", restaurant);
            jdbc.update("delete from restaurant_service_settings where restaurant_id = ?", restaurant);
            jdbc.update("delete from restaurant_business_hours where restaurant_id = ?", restaurant);
        }
        users.forEach(user -> jdbc.update("delete from users where id = ?", user));
        restaurants.forEach(restaurant -> jdbc.update("delete from restaurants where id = ?", restaurant));
    }

    @Test
    void concurrentSignUpsGetDistinctGaplessSequences() throws Exception {
        int parties = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(parties);
        try {
            List<Future<WaitlistEntry>> results = new ArrayList<>();
            for (int i = 0; i < parties; i++) {
                String phone = "09000000%02d".formatted(i);
                Callable<WaitlistEntry> task = () -> {
                    start.await();
                    return waitlist.register(a.slug, a.staff, a.id, phoneCommand(UUID.randomUUID().toString(), 2,
                            phone)).entry();
                };
                results.add(pool.submit(task));
            }
            start.countDown();
            List<Integer> sequences = new ArrayList<>();
            for (Future<WaitlistEntry> result : results) {
                sequences.add(result.get().sequence());
            }
            assertThat(sequences).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, parties).boxed().toList());
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from waitlist_events e join waitlist_entries w "
                + "on w.id = e.entry_id where w.restaurant_id = ? and e.event_type = 'REGISTERED'",
                Integer.class, a.id)).isEqualTo(parties);
    }

    @Test
    void registrationBuildsQueueNumberAndPartiesAhead() {
        WaitlistEntry first = register(a, "0901111111");
        WaitlistEntry second = register(a, "0902222222");

        assertThat(first.queueNumber()).isEqualTo("A-001");
        assertThat(second.queueNumber()).isEqualTo("A-002");
        assertThat(second.serviceDate()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(second.partiesAhead()).isEqualTo(1);
        assertThat(waitlist.venueSummary(a.slug, a.id).waitingParties()).isEqualTo(2);

        waitlist.seat(first.id(), a.id, a.staff);
        assertThat(waitlist.staffQueue(a.id, null).entries())
                .extracting(WaitlistEntry::partiesAhead).containsExactly(0, 0);
    }

    @Test
    void idempotentReplayReturnsOriginalAndDifferentPayloadConflicts() {
        var first = waitlist.register(a.slug, a.staff, a.id, phoneCommand("key-1", 2, "0901111111"));
        var replay = waitlist.register(a.slug, a.staff, a.id, phoneCommand("key-1", 2, "090 111 1111"));

        assertThat(first.idempotentReplay()).isFalse();
        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(replay.entry().id()).isEqualTo(first.entry().id());
        assertCode(() -> waitlist.register(a.slug, a.staff, a.id, phoneCommand("key-1", 3, "0901111111")),
                Code.WAITLIST_IDEMPOTENCY_CONFLICT);
        assertThat(waitlist.staffQueue(a.id, null).entries()).hasSize(1);
    }

    @Test
    void onlyOneActiveTicketPerPhoneAndPerCustomer() {
        register(a, "0901111111");
        assertCode(() -> register(a, "0901111111"), Code.WAITLIST_ALREADY_QUEUED);
        // Another restaurant is fine.
        register(b, "0901111111");

        UUID customer = customer("0907777777");
        WaitlistEntry member = registerMember(a, customer);
        assertThat(member.registrationMethod().name()).isEqualTo("MEMBER_QR");
        assertCode(() -> registerMember(a, customer), Code.WAITLIST_ALREADY_QUEUED);
        // The member's phone is also taken by the phone path.
        assertCode(() -> register(a, "0907777777"), Code.WAITLIST_ALREADY_QUEUED);

        // A closed ticket frees the phone again.
        waitlist.customerCancel(member.id(), customer);
        assertThat(registerMember(a, customer).queueNumber()).isEqualTo("A-003");
    }

    @Test
    void allowedTransitionsWriteEventsAndRepeatsAreIdempotent() {
        WaitlistEntry entry = register(a, "0901111111");

        WaitlistEntry called = waitlist.call(entry.id(), a.id, a.staff);
        assertThat(called.status()).isEqualTo(WaitlistStatus.CALLED);
        assertThat(called.callCount()).isEqualTo(1);
        assertThat(called.calledAt()).isEqualTo(NOW);
        assertThat(waitlist.call(entry.id(), a.id, a.staff).callCount()).isEqualTo(2);
        WaitlistEntry seated = waitlist.seat(entry.id(), a.id, a.staff);
        assertThat(seated.status()).isEqualTo(WaitlistStatus.SEATED);
        assertThat(seated.seatedAt()).isEqualTo(NOW);
        assertThat(waitlist.seat(entry.id(), a.id, a.staff).version()).isEqualTo(seated.version());

        WaitlistEntry noShow = register(a, "0902222222");
        waitlist.call(noShow.id(), a.id, a.staff);
        assertThat(waitlist.noShow(noShow.id(), a.id, a.staff).status()).isEqualTo(WaitlistStatus.NO_SHOW);
        assertThat(waitlist.noShow(noShow.id(), a.id, a.staff).status()).isEqualTo(WaitlistStatus.NO_SHOW);

        WaitlistEntry cancelled = waitlist.cancel(register(a, "0903333333").id(), a.id, a.staff, " left ");
        assertThat(cancelled.status()).isEqualTo(WaitlistStatus.CANCELLED);
        assertThat(cancelled.cancelReason()).isEqualTo("left");
        assertThat(waitlist.cancel(cancelled.id(), a.id, a.staff, null).status()).isEqualTo(WaitlistStatus.CANCELLED);

        assertThat(jdbc.queryForList("select event_type from waitlist_events where entry_id = ? order by created_at",
                String.class, entry.id())).containsExactly("REGISTERED", "CALLED", "CALLED", "SEATED");
        assertThat(jdbc.queryForObject("select actor_user_id from waitlist_events where entry_id = ? "
                + "and event_type = 'SEATED'", UUID.class, entry.id())).isEqualTo(a.staff);
    }

    @Test
    void forbiddenTransitionsAreRejected() {
        WaitlistEntry waiting = register(a, "0901111111");
        assertCode(() -> waitlist.noShow(waiting.id(), a.id, a.staff), Code.WAITLIST_INVALID_TRANSITION);

        waitlist.seat(waiting.id(), a.id, a.staff);
        assertCode(() -> waitlist.call(waiting.id(), a.id, a.staff), Code.WAITLIST_INVALID_TRANSITION);
        assertCode(() -> waitlist.cancel(waiting.id(), a.id, a.staff, null), Code.WAITLIST_INVALID_TRANSITION);
        assertCode(() -> waitlist.noShow(waiting.id(), a.id, a.staff), Code.WAITLIST_INVALID_TRANSITION);

        WaitlistEntry cancelled = register(a, "0902222222");
        waitlist.cancel(cancelled.id(), a.id, a.staff, null);
        assertCode(() -> waitlist.seat(cancelled.id(), a.id, a.staff), Code.WAITLIST_INVALID_TRANSITION);
        assertCode(() -> waitlist.call(cancelled.id(), a.id, a.staff), Code.WAITLIST_INVALID_TRANSITION);

        WaitlistEntry noShow = register(a, "0903333333");
        waitlist.call(noShow.id(), a.id, a.staff);
        waitlist.noShow(noShow.id(), a.id, a.staff);
        assertCode(() -> waitlist.seat(noShow.id(), a.id, a.staff), Code.WAITLIST_INVALID_TRANSITION);
        assertCode(() -> waitlist.cancel(noShow.id(), a.id, a.staff, null), Code.WAITLIST_INVALID_TRANSITION);
    }

    @Test
    void callIsLimitedToMaxCalls() {
        settings.updateForOwner(a.id, a.staff, null, "VIP", 2);
        WaitlistEntry entry = register(a, "0901111111");
        assertThat(entry.queueNumber()).isEqualTo("VIP-001");

        waitlist.call(entry.id(), a.id, a.staff);
        waitlist.call(entry.id(), a.id, a.staff);
        assertCode(() -> waitlist.call(entry.id(), a.id, a.staff), Code.WAITLIST_MAX_CALLS_REACHED);
        assertThat(waitlist.noShow(entry.id(), a.id, a.staff).callCount()).isEqualTo(2);
    }

    @Test
    void staffAndCustomersOnlyReachTheirOwnEntries() {
        WaitlistEntry entryB = register(b, "0901111111");

        assertCode(() -> waitlist.venueSummary(b.slug, a.id), Code.WAITLIST_FORBIDDEN);
        assertCode(() -> waitlist.register(b.slug, a.staff, a.id, phoneCommand("x", 2, "0909999999")),
                Code.WAITLIST_FORBIDDEN);
        assertCode(() -> waitlist.call(entryB.id(), a.id, a.staff), Code.WAITLIST_NOT_FOUND);
        assertCode(() -> waitlist.seat(entryB.id(), a.id, a.staff), Code.WAITLIST_NOT_FOUND);
        assertCode(() -> waitlist.cancel(entryB.id(), a.id, a.staff, null), Code.WAITLIST_NOT_FOUND);
        assertThat(waitlist.staffQueue(a.id, null).entries()).isEmpty();

        UUID owner = customer("0905555555");
        UUID stranger = customer("0906666666");
        WaitlistEntry mine = registerMember(a, owner);
        assertThat(waitlist.customerEntry(mine.id(), owner).id()).isEqualTo(mine.id());
        assertCode(() -> waitlist.customerEntry(mine.id(), stranger), Code.WAITLIST_NOT_FOUND);
        assertCode(() -> waitlist.customerCancel(mine.id(), stranger), Code.WAITLIST_NOT_FOUND);
        assertCode(() -> waitlist.customerEntry(entryB.id(), owner), Code.WAITLIST_NOT_FOUND);
        assertThat(waitlist.customerEntries(owner, true)).extracting(WaitlistEntry::id).containsExactly(mine.id());
        assertThat(waitlist.customerEntries(stranger, true)).isEmpty();
    }

    @Test
    void memberTokenMustBeValid() {
        UUID customer = customer("0905555555");
        String expired = memberTokens.issue(customer).token();
        CLOCK.now = NOW.plusSeconds(121);
        assertCode(() -> waitlist.register(a.slug, a.staff, a.id, memberCommand("m1", expired)),
                Code.WAITLIST_MEMBER_TOKEN_INVALID);
        assertCode(() -> waitlist.register(a.slug, a.staff, a.id, memberCommand("m2", "not-a-token")),
                Code.WAITLIST_MEMBER_TOKEN_INVALID);
        // A staff account is not a member, even with a valid signature.
        assertCode(() -> waitlist.register(a.slug, a.staff, a.id,
                memberCommand("m3", memberTokens.issue(a.staff).token())), Code.WAITLIST_MEMBER_TOKEN_INVALID);
    }

    @Test
    void disabledWaitlistRejectsRegistrationAndActivationNeedsTheGate() {
        Venue off = venue(false);
        assertThat(waitlist.venueSummary(off.slug, off.id).enabled()).isFalse();
        assertCode(() -> register(off, "0901111111"), Code.WAITLIST_DISABLED);

        // No business hours: the gate refuses.
        jdbc.update("delete from restaurant_business_hours where restaurant_id = ?", off.id);
        assertThatThrownBy(() -> settings.updateForAdministration(
                off.id, null, PreOrderMode.DISABLED, null, true, null))
                .isInstanceOfSatisfying(PreOrderException.class, error ->
                        assertThat(error.code()).isEqualTo(PreOrderException.Code.WAITLIST_ACTIVATION_GATE));
        // Business hours but not approved: still refused.
        businessHours(off.id);
        jdbc.update("update restaurants set approval_status = 'PENDING' where id = ?", off.id);
        assertThatThrownBy(() -> settings.updateForAdministration(
                off.id, null, PreOrderMode.DISABLED, null, true, null)).isInstanceOf(PreOrderException.class);

        jdbc.update("update restaurants set approval_status = 'ACTIVE' where id = ?", off.id);
        assertThat(settings.updateForAdministration(off.id, null, PreOrderMode.DISABLED, null, true, null)
                .waitlistEnabled()).isTrue();
        // Owner settings stay editable and never flip the switch.
        assertThat(settings.updateForOwner(off.id, null, null, "B", 5).waitlistEnabled()).isTrue();
        assertThat(register(off, "0901111111").queueNumber()).isEqualTo("B-001");
    }

    @Test
    void guestNameIsTrimmedValidatedAndOnlyKeptForPhone() {
        WaitlistEntry named = waitlist.register(a.slug, a.staff, a.id,
                phoneCommand("named", 2, "0901111111", "  Lan  ")).entry();
        assertThat(named.customerName()).isEqualTo("Lan");
        assertThat(waitlist.staffQueue(a.id, null).entries().get(0).customerName()).isEqualTo("Lan");
        assertThat(waitlist.register(a.slug, a.staff, a.id, phoneCommand("blank", 2, "0902222222", "   "))
                .entry().customerName()).isNull();
        assertCode(() -> waitlist.register(a.slug, a.staff, a.id,
                phoneCommand("long", 2, "0903333333", "x".repeat(121))), Code.WAITLIST_INVALID_REQUEST);
        // The name is part of the idempotency fingerprint.
        assertCode(() -> waitlist.register(a.slug, a.staff, a.id, phoneCommand("named", 2, "0901111111", "Mai")),
                Code.WAITLIST_IDEMPOTENCY_CONFLICT);
        assertThat(waitlist.register(a.slug, a.staff, a.id, phoneCommand("named", 2, "0901111111", "Lan"))
                .idempotentReplay()).isTrue();

        // MEMBER_QR ignores the typed name and shows the account name.
        assertThat(registerMember(a, customer("0907777777")).customerName()).isEqualTo("Waitlist Guest");
    }

    @Test
    void seatCreatesExactlyOneLinkedWalkInAndReseatIsIdempotent() {
        UUID slot = slot(a, 10);
        WaitlistEntry entry = register(a, "0901111111");

        WaitlistEntry seated = waitlist.seat(entry.id(), a.id, a.staff);
        assertThat(seated.reservationId()).isNotNull();
        assertThat(waitlist.seat(entry.id(), a.id, a.staff).reservationId()).isEqualTo(seated.reservationId());
        assertThat(waitlist.staffQueue(a.id, null).entries().get(0).reservationId())
                .isEqualTo(seated.reservationId());

        assertThat(jdbc.queryForObject("select count(*) from reservations where restaurant_id = ?",
                Integer.class, a.id)).isEqualTo(1);
        Map<String, Object> reservation = jdbc.queryForMap("select * from reservations where id = ?",
                seated.reservationId());
        assertThat(reservation).containsEntry("customer_name", "Khách A-001")
                .containsEntry("customer_phone", "0901111111")
                .containsEntry("party_size", 2)
                .containsEntry("status", "CONFIRMED")
                .containsEntry("visit_status", "ARRIVED")
                .containsEntry("capacity_override", false)
                .containsEntry("booking_slot_id", slot)
                .containsEntry("checked_in_by", a.staff);
        assertThat(reservation.get("customer_id")).isNull();
        assertThat(jdbc.queryForObject("select capacity_reserved from booking_slots where id = ?",
                Integer.class, slot)).isEqualTo(2);
        assertThat(jdbc.queryForList("select event_type from reservation_events where reservation_id = ? "
                + "order by created_at", String.class, seated.reservationId()))
                .containsExactly("REQUESTED", "CONFIRMED", "CHECKED_IN");
    }

    @Test
    void seatUsesGuestOrMemberNameAndLinksTheMember() {
        slot(a, 10);
        WaitlistEntry named = waitlist.register(a.slug, a.staff, a.id,
                phoneCommand("named", 3, "0901111111", "Lan")).entry();
        UUID customer = customer("0907777777");
        WaitlistEntry member = registerMember(a, customer);

        UUID namedReservation = waitlist.seat(named.id(), a.id, a.staff).reservationId();
        UUID memberReservation = waitlist.seat(member.id(), a.id, a.staff).reservationId();

        assertThat(jdbc.queryForMap("select customer_name, party_size from reservations where id = ?",
                namedReservation)).containsEntry("customer_name", "Lan").containsEntry("party_size", 3);
        assertThat(jdbc.queryForMap("select customer_name, customer_id, customer_phone from reservations "
                + "where id = ?", memberReservation)).containsEntry("customer_name", "Waitlist Guest")
                .containsEntry("customer_id", customer).containsEntry("customer_phone", "0907777777");
    }

    @Test
    void seatIsNeverBlockedByAFullSlot() {
        UUID slot = slot(a, 1);
        WaitlistEntry entry = register(a, "0901111111");

        WaitlistEntry seated = waitlist.seat(entry.id(), a.id, a.staff);

        assertThat(seated.status()).isEqualTo(WaitlistStatus.SEATED);
        assertThat(jdbc.queryForObject("select capacity_override from reservations where id = ?",
                Boolean.class, seated.reservationId())).isTrue();
        assertThat(jdbc.queryForObject("select capacity_reserved from booking_slots where id = ?",
                Integer.class, slot)).isZero();
    }

    @Test
    void seatWithoutAnActiveSlotSeatsWithoutReservation() {
        WaitlistEntry entry = register(a, "0901111111");

        WaitlistEntry seated = waitlist.seat(entry.id(), a.id, a.staff);

        assertThat(seated.status()).isEqualTo(WaitlistStatus.SEATED);
        assertThat(seated.reservationId()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from reservations where restaurant_id = ?",
                Integer.class, a.id)).isZero();
    }

    @Test
    void serviceDayFollowsTheRestaurantTimezone() {
        CLOCK.now = Instant.parse("2026-12-08T16:59:00Z"); // 23:59 on 8 Dec in Ho Chi Minh City
        WaitlistEntry late = register(a, "0901111111");
        CLOCK.now = Instant.parse("2026-12-08T17:01:00Z"); // 00:01 on 9 Dec there, still 8 Dec in UTC
        WaitlistEntry nextDay = register(a, "0901111111");

        assertThat(late.serviceDate()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(nextDay.serviceDate()).isEqualTo(LocalDate.of(2026, 12, 9));
        assertThat(nextDay.queueNumber()).isEqualTo("A-001");
        assertThat(waitlist.staffQueue(a.id, null).serviceDate()).isEqualTo(LocalDate.of(2026, 12, 9));
        assertThat(waitlist.staffQueue(a.id, LocalDate.of(2026, 12, 8)).entries())
                .extracting(WaitlistEntry::id).containsExactly(late.id());
    }

    private WaitlistEntry register(Venue venue, String phone) {
        return waitlist.register(venue.slug, venue.staff, venue.id,
                phoneCommand(UUID.randomUUID().toString(), 2, phone)).entry();
    }

    private WaitlistEntry registerMember(Venue venue, UUID customer) {
        return waitlist.register(venue.slug, venue.staff, venue.id,
                memberCommand(UUID.randomUUID().toString(), memberTokens.issue(customer).token())).entry();
    }

    private static RegistrationCommand phoneCommand(String key, int partySize, String phone) {
        return phoneCommand(key, partySize, phone, null);
    }

    private static RegistrationCommand phoneCommand(String key, int partySize, String phone, String name) {
        return new RegistrationCommand(key, partySize, "PHONE", phone, null, name);
    }

    private static RegistrationCommand memberCommand(String key, String token) {
        return new RegistrationCommand(key, 2, "MEMBER_QR", null, token, "Typed Name");
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Code code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(WaitlistException.class,
                error -> assertThat(error.code()).isEqualTo(code));
    }

    private Venue venue(boolean enabled) {
        UUID id = UUID.randomUUID();
        UUID staff = UUID.randomUUID();
        String slug = "waitlist-test-" + id;
        jdbc.update("""
                insert into restaurants (id, slug, name, city_slug, approval_status, timezone)
                values (?, ?, 'Waitlist Test', 'ho-chi-minh-city', 'ACTIVE', 'Asia/Ho_Chi_Minh')
                """, id, slug);
        restaurants.add(id);
        jdbc.update("""
                insert into users (id, userid, password_hash, name, role, status, restaurant_id)
                values (?, ?, 'unused', 'Waitlist Staff', 'STAFF', 'ACTIVE', ?)
                """, staff, "wl-" + staff.toString().substring(0, 24), id);
        users.add(staff);
        businessHours(id);
        if (enabled) {
            jdbc.update("insert into restaurant_service_settings (restaurant_id, waitlist_enabled) values (?, true)", id);
        }
        return new Venue(id, slug, staff);
    }

    /** A bookable slot running now (02:30-04:00 UTC around NOW). */
    private UUID slot(Venue venue, int capacity) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into booking_slots (id, restaurant_id, starts_at, ends_at, capacity_total)
                values (?, ?, ?, ?, ?)
                """, id, venue.id, Timestamp.from(NOW.minusSeconds(1800)), Timestamp.from(NOW.plusSeconds(3600)),
                capacity);
        return id;
    }

    private void businessHours(UUID restaurantId) {
        jdbc.update("""
                insert into restaurant_business_hours (id, restaurant_id, day_of_week, opens_at, closes_at)
                values (?, ?, 1, '10:00', '22:00')
                """, UUID.randomUUID(), restaurantId);
    }

    private UUID customer(String phone) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users (id, userid, password_hash, name, phone, role, status)
                values (?, ?, 'unused', 'Waitlist Guest', ?, 'CUSTOMER', 'ACTIVE')
                """, id, "wl-" + id.toString().substring(0, 24), phone);
        users.add(id);
        return id;
    }

    private record Venue(UUID id, String slug, UUID staff) {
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
        Clock waitlistTestClock() {
            return CLOCK;
        }
    }
}
