package com.sibang.hankki.reservation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import com.sibang.hankki.reservation.application.exception.ReservationNotFoundException;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand.PreOrderItem;
import com.sibang.hankki.reservation.application.port.in.CreateReservationResult;
import com.sibang.hankki.reservation.application.port.out.ReservationEventPersistencePort;
import com.sibang.hankki.reservation.application.port.out.ReservationPreOrderPersistencePort;
import com.sibang.hankki.reservation.domain.model.ReservationEventType;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrder;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrderStatus;
import com.sibang.hankki.restaurant.adapter.out.persistence.entity.RestaurantBookingSettings;
import com.sibang.hankki.restaurant.adapter.out.persistence.repository.RestaurantBookingSettingsRepository;
import com.sibang.hankki.restaurant.application.RestaurantServiceSettingsService;
import com.sibang.hankki.restaurant.domain.model.ConfirmationMode;
import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest
@Import(ReservationPreOrderPersistenceTest.FixedClockConfiguration.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ReservationPreOrderPersistenceTest {

    private static final Instant NOW = Instant.parse("2026-10-01T03:00:00Z");

    @Autowired private CreateReservationService createService;
    @Autowired private CustomerReservationService customerService;
    @Autowired private OwnerReservationCommandService ownerService;
    @Autowired private RestaurantServiceSettingsService serviceSettingsService;
    @Autowired private ReservationPreOrderPersistencePort preOrderPort;
    @Autowired private RestaurantBookingSettingsRepository settingsRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private ReservationEventPersistencePort eventPort;

    private UUID restaurantId;
    private UUID otherRestaurantId;
    private UUID ownerId;
    private UUID slotId;
    private UUID phoId;
    private UUID foreignMenuId;

    @BeforeEach
    void setUp() {
        restaurantId = UUID.randomUUID();
        otherRestaurantId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        slotId = UUID.randomUUID();
        phoId = UUID.randomUUID();
        foreignMenuId = UUID.randomUUID();
        for (UUID id : List.of(restaurantId, otherRestaurantId)) {
            jdbc.update("""
                    insert into restaurants (id, slug, name, city_slug, approval_status)
                    values (?, ?, 'Pre-order Test', 'ho-chi-minh-city', 'ACTIVE')
                    """, id, "pre-order-test-" + id);
        }
        jdbc.update("""
                insert into users (id, userid, password_hash, name, role, status, restaurant_id)
                values (?, ?, 'unused-test-hash', 'Test Owner', 'OWNER', 'ACTIVE', ?)
                """, ownerId, "po-owner-" + ownerId.toString().substring(0, 20), restaurantId);
        settingsRepository.saveAndFlush(new RestaurantBookingSettings(
                restaurantId, 20, (short) 60, (short) 90, (short) 10, 30, ConfirmationMode.AUTO, null,
                (short) 30, (short) 1, (short) 10, (short) 11, 120, 15));
        Instant startsAt = LocalDate.of(2026, 10, 5).atTime(18, 30).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        jdbc.update("""
                insert into booking_slots (id, restaurant_id, starts_at, ends_at, capacity_total, capacity_reserved)
                values (?, ?, ?, ?, 10, 0)
                """, slotId, restaurantId, Timestamp.from(startsAt), Timestamp.from(startsAt.plusSeconds(5400)));
        jdbc.update("insert into menus (id, restaurant_id, name, price) values (?, ?, 'Pho bo', 85000)",
                phoId, restaurantId);
        jdbc.update("insert into menus (id, restaurant_id, name, price) values (?, ?, 'Other pho', 1000)",
                foreignMenuId, otherRestaurantId);
        serviceSettingsService.updateForAdministration(restaurantId, null, PreOrderMode.PAY_AT_RESTAURANT, null, null, null);
    }

    @AfterEach
    void cleanUp() {
        String reservationsOf = "(select id from reservations where restaurant_id = ?)";
        jdbc.update("delete from reservation_pre_order_items where pre_order_id in "
                + "(select id from reservation_pre_orders where restaurant_id = ?)", restaurantId);
        jdbc.update("delete from reservation_pre_orders where restaurant_id = ?", restaurantId);
        jdbc.update("delete from reservation_events where reservation_id in " + reservationsOf, restaurantId);
        jdbc.update("delete from reservation_proposals where reservation_id in " + reservationsOf, restaurantId);
        jdbc.update("delete from reservations where restaurant_id = ?", restaurantId);
        jdbc.update("delete from booking_slots where restaurant_id = ?", restaurantId);
        jdbc.update("delete from restaurant_booking_settings where restaurant_id = ?", restaurantId);
        for (UUID id : List.of(restaurantId, otherRestaurantId)) {
            jdbc.update("delete from restaurant_service_settings where restaurant_id = ?", id);
            jdbc.update("delete from menus where restaurant_id = ?", id);
        }
        jdbc.update("delete from users where id = ?", ownerId);
        jdbc.update("delete from restaurants where id in (?, ?)", restaurantId, otherRestaurantId);
    }

    @Test
    void snapshotSurvivesMenuEditsAndLegacyRequestsCreateNoPreOrder() {
        CreateReservationResult created = create("snapshot", List.of(new PreOrderItem(phoId, 2)));
        jdbc.update("update menus set price = 99000, name = 'Pho bo dac biet' where id = ?", phoId);

        ReservationPreOrder stored = preOrderPort.findByReservationId(created.reservation().id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(ReservationPreOrderStatus.SUBMITTED);
        assertThat(stored.subtotal()).isEqualByComparingTo("170000");
        assertThat(stored.items()).singleElement().satisfies(item -> {
            assertThat(item.name()).isEqualTo("Pho bo");
            assertThat(item.unitPrice()).isEqualByComparingTo("85000");
            assertThat(item.lineTotal()).isEqualByComparingTo("170000");
        });
        assertThat(eventTypes(created.reservation().id())).contains("PRE_ORDER_SUBMITTED");

        CreateReservationResult legacy = create("legacy", List.of());
        assertThat(legacy.preOrder()).isNull();
        assertThat(preOrderPort.findByReservationId(legacy.reservation().id())).isEmpty();
    }

    @Test
    void foreignMenuItemIsRejectedWithoutSideEffects() {
        assertThatThrownBy(() -> create("foreign", List.of(new PreOrderItem(foreignMenuId, 1))))
                .isInstanceOfSatisfying(PreOrderException.class, error ->
                        assertThat(error.code()).isEqualTo(PreOrderException.Code.PRE_ORDER_MENU_ITEM_NOT_FOUND));
        assertThat(count("select count(*) from reservations where restaurant_id = ?")).isZero();
    }

    @Test
    void failureAfterPreOrderInsertRollsBackEverything() {
        doThrow(new IllegalStateException("event failure")).when(eventPort)
                .append(argThat(event -> event.eventType() == ReservationEventType.PRE_ORDER_SUBMITTED));

        assertThatThrownBy(() -> create("rollback", List.of(new PreOrderItem(phoId, 1))))
                .isInstanceOf(IllegalStateException.class);

        assertThat(count("select count(*) from reservations where restaurant_id = ?")).isZero();
        assertThat(count("select count(*) from reservation_pre_orders where restaurant_id = ?")).isZero();
        assertThat(count("select capacity_reserved from booking_slots where restaurant_id = ?")).isZero();
    }

    @Test
    void ownerDecidesOnlyOwnRestaurantAndOnlyFromSubmitted() {
        UUID reservationId = create("decide", List.of(new PreOrderItem(phoId, 1))).reservation().id();

        assertThatThrownBy(() -> ownerService.acceptPreOrder(reservationId, otherRestaurantId, ownerId))
                .isInstanceOf(ReservationNotFoundException.class);
        ownerService.acceptPreOrder(reservationId, restaurantId, ownerId);
        assertThatThrownBy(() -> ownerService.declinePreOrder(reservationId, restaurantId, ownerId, "late"))
                .isInstanceOfSatisfying(PreOrderException.class, error ->
                        assertThat(error.code()).isEqualTo(PreOrderException.Code.PRE_ORDER_INVALID_STATE));

        ReservationPreOrder accepted = preOrderPort.findByReservationId(reservationId).orElseThrow();
        assertThat(accepted.status()).isEqualTo(ReservationPreOrderStatus.ACCEPTED);
        assertThat(accepted.decidedBy()).isEqualTo(ownerId);
        assertThat(accepted.decidedAt()).isEqualTo(NOW);
        assertThat(accepted.version()).isEqualTo(1);
        assertThat(eventTypes(reservationId)).contains("PRE_ORDER_ACCEPTED");
    }

    @Test
    void cancellingTheReservationCancelsAnAcceptedPreOrder() {
        CreateReservationResult created = create("cascade", List.of(new PreOrderItem(phoId, 1)));
        ownerService.acceptPreOrder(created.reservation().id(), restaurantId, ownerId);

        customerService.cancel(created.reservation().id(), created.managementToken());

        assertThat(preOrderPort.findByReservationId(created.reservation().id()).orElseThrow().status())
                .isEqualTo(ReservationPreOrderStatus.CANCELLED);
        assertThat(eventTypes(created.reservation().id())).contains("CANCELLED_BY_CUSTOMER", "PRE_ORDER_CANCELLED");
    }

    @Test
    void databaseRejectsPreOrderForAnotherRestaurantsReservation() {
        UUID reservationId = create("mismatch", List.of()).reservation().id();

        assertThatThrownBy(() -> jdbc.update("""
                insert into reservation_pre_orders (id, reservation_id, restaurant_id, subtotal, currency)
                values (?, ?, ?, 0, 'VND')
                """, UUID.randomUUID(), reservationId, otherRestaurantId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void activationGateIgnoresDeletedAndUnavailableMenus() {
        jdbc.update("update menus set is_available = false where id = ?", foreignMenuId);
        assertThatThrownBy(() -> serviceSettingsService.updateForAdministration(
                otherRestaurantId, null, PreOrderMode.PAY_AT_RESTAURANT, null, null, null))
                .isInstanceOf(PreOrderException.class);
        jdbc.update("update menus set is_available = true, deleted_at = current_timestamp where id = ?", foreignMenuId);
        assertThatThrownBy(() -> serviceSettingsService.updateForAdministration(
                otherRestaurantId, null, PreOrderMode.PAY_AT_RESTAURANT, null, null, null))
                .isInstanceOf(PreOrderException.class);
        assertThat(serviceSettingsService.get(otherRestaurantId).preOrderEnabled()).isFalse();
    }

    private CreateReservationResult create(String key, List<PreOrderItem> items) {
        return createService.create(new CreateReservationCommand(
                key + "-" + restaurantId, "pre-order-test-" + restaurantId, "2026-10-05", "18:30", 2,
                "Pre Order Guest", "0900000000", null, null, null, items));
    }

    private List<String> eventTypes(UUID reservationId) {
        return jdbc.queryForList(
                "select event_type from reservation_events where reservation_id = ? order by created_at, id",
                String.class, reservationId);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, restaurantId);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
