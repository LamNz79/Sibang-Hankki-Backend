package com.sibang.hankki.reservation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sibang.hankki.reservation.application.exception.ReservationIdempotencyConflictException;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand.PreOrderItem;
import com.sibang.hankki.reservation.application.port.out.ReservationEventPersistencePort;
import com.sibang.hankki.reservation.application.port.out.ReservationPersistencePort;
import com.sibang.hankki.reservation.application.port.out.ReservationPreOrderPersistencePort;
import com.sibang.hankki.reservation.domain.model.ReservationEvent;
import com.sibang.hankki.reservation.domain.model.ReservationEventType;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrder;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrderStatus;
import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.restaurant.application.exception.PreOrderException.Code;
import com.sibang.hankki.restaurant.application.model.OwnerMenu;
import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.application.port.out.BookingSettings;
import com.sibang.hankki.restaurant.application.port.out.BookingSettingsPort;
import com.sibang.hankki.restaurant.application.port.out.BookingSlotData;
import com.sibang.hankki.restaurant.application.port.out.BookingSlotPort;
import com.sibang.hankki.restaurant.application.port.out.OwnerMenuPort;
import com.sibang.hankki.restaurant.application.port.out.RestaurantCatalogPort;
import com.sibang.hankki.restaurant.application.port.out.RestaurantData;
import com.sibang.hankki.restaurant.application.port.out.RestaurantServiceSettingsPort;
import com.sibang.hankki.restaurant.domain.model.ConfirmationMode;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import com.sibang.hankki.user.application.port.in.CustomerProfileUseCase;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CreateReservationPreOrderServiceTest {

    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SLOT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID PHO = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID TEA = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID SOLD_OUT = UUID.fromString("10000000-0000-0000-0000-000000000003");
    private static final Instant NOW = Instant.parse("2026-10-01T03:00:00Z");

    @Mock private RestaurantCatalogPort restaurantCatalogPort;
    @Mock private BookingSettingsPort bookingSettingsPort;
    @Mock private BookingSlotPort bookingSlotPort;
    @Mock private ReservationPersistencePort reservationPort;
    @Mock private ReservationEventPersistencePort eventPort;
    @Mock private CustomerProfileUseCase customerProfileUseCase;
    @Mock private RestaurantServiceSettingsPort serviceSettingsPort;
    @Mock private OwnerMenuPort menuPort;
    @Mock private ReservationPreOrderPersistencePort preOrderPort;

    private CreateReservationService service;

    @BeforeEach
    void setUp() {
        service = new CreateReservationService(
                restaurantCatalogPort, bookingSettingsPort, bookingSlotPort, reservationPort, eventPort,
                customerProfileUseCase, serviceSettingsPort, menuPort, preOrderPort, Clock.fixed(NOW, ZoneOffset.UTC));
        RestaurantData restaurant = new RestaurantData(
                RESTAURANT_ID, "anan-saigon", "Anan", "", "", "", "", "", "", "", "", "Asia/Ho_Chi_Minh");
        lenient().when(restaurantCatalogPort.findActiveRestaurantBySlug("anan-saigon"))
                .thenReturn(Optional.of(restaurant));
        lenient().when(restaurantCatalogPort.findRestaurantById(RESTAURANT_ID)).thenReturn(Optional.of(restaurant));
        lenient().when(bookingSettingsPort.findByRestaurantId(RESTAURANT_ID)).thenReturn(Optional.of(
                new BookingSettings(RESTAURANT_ID, 20, 60, 90, ConfirmationMode.MANUAL, null, 30, 1, 10, 11)));
        Instant startsAt = LocalDate.of(2026, 10, 5).atTime(18, 30).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        lenient().when(bookingSlotPort.findByRestaurantIdAndStartsAt(eq(RESTAURANT_ID), any()))
                .thenReturn(Optional.of(new BookingSlotData(SLOT_ID, RESTAURANT_ID, startsAt, startsAt.plusSeconds(5400))));
        lenient().when(reservationPort.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(eventPort.append(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(menuPort.findAll(RESTAURANT_ID)).thenReturn(new OwnerMenu(List.of(), List.of(
                menuItem(PHO, "Pho bo", "85000.00", true),
                menuItem(TEA, "Tra da", "10000.00", true),
                menuItem(SOLD_OUT, "Bun cha", "70000.00", false))));
    }

    @Test
    void requestsWithoutItemsKeepWorkingAndNeverTouchPreOrders() {
        var result = service.create(command("legacy", List.of()));

        assertThat(result.preOrder()).isNull();
        verifyNoInteractions(serviceSettingsPort, menuPort, preOrderPort);
    }

    @Test
    void pricesItemsFromTheMenuAndSnapshotsThemWithTheReservation() {
        givenPreOrder(PreOrderMode.PAY_AT_RESTAURANT, null);

        var result = service.create(command("priced", List.of(new PreOrderItem(PHO, 2), new PreOrderItem(TEA, 3))));

        ArgumentCaptor<ReservationPreOrder> saved = ArgumentCaptor.forClass(ReservationPreOrder.class);
        verify(preOrderPort).create(saved.capture());
        ReservationPreOrder preOrder = saved.getValue();
        assertThat(preOrder.reservationId()).isEqualTo(result.reservation().id());
        assertThat(preOrder.restaurantId()).isEqualTo(RESTAURANT_ID);
        assertThat(preOrder.status()).isEqualTo(ReservationPreOrderStatus.SUBMITTED);
        assertThat(preOrder.paymentMode()).isEqualTo("PAY_AT_RESTAURANT");
        assertThat(preOrder.subtotal()).isEqualByComparingTo("200000");
        assertThat(preOrder.currency()).isEqualTo("VND");
        assertThat(preOrder.items()).extracting(ReservationPreOrder.Item::name, ReservationPreOrder.Item::quantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Pho bo", 2),
                        org.assertj.core.groups.Tuple.tuple("Tra da", 3));
        assertThat(preOrder.items().get(0).lineTotal()).isEqualByComparingTo("170000");
        assertThat(result.preOrder().subtotal()).isEqualByComparingTo("200000");

        ArgumentCaptor<ReservationEvent> events = ArgumentCaptor.forClass(ReservationEvent.class);
        verify(eventPort, org.mockito.Mockito.times(2)).append(events.capture());
        assertThat(events.getAllValues()).extracting(ReservationEvent::eventType)
                .containsExactly(ReservationEventType.REQUESTED, ReservationEventType.PRE_ORDER_SUBMITTED);
    }

    @Test
    void rejectsWhenTheRestaurantHasPreOrderDisabled() {
        when(serviceSettingsPort.findByRestaurantId(RESTAURANT_ID)).thenReturn(Optional.empty());

        assertRejected(List.of(new PreOrderItem(PHO, 1)), Code.PRE_ORDER_DISABLED);
    }

    @Test
    void rejectsItemsThatAreNotOnThisRestaurantsActiveMenu() {
        givenPreOrder(PreOrderMode.PAY_AT_RESTAURANT, null);

        // The menu port only returns non-deleted items of this restaurant, so foreign or deleted ids are absent.
        assertRejected(List.of(new PreOrderItem(UUID.randomUUID(), 1)), Code.PRE_ORDER_MENU_ITEM_NOT_FOUND);
    }

    @Test
    void rejectsUnavailableItems() {
        givenPreOrder(PreOrderMode.PAY_AT_RESTAURANT, null);

        assertRejected(List.of(new PreOrderItem(SOLD_OUT, 1)), Code.PRE_ORDER_MENU_ITEM_UNAVAILABLE);
    }

    @Test
    void rejectsQuantityOutOfRangeDuplicatesAndTooManyLinesBeforeAnyLookup() {
        assertRejected(List.of(new PreOrderItem(PHO, 0)), Code.PRE_ORDER_INVALID_QUANTITY);
        assertRejected(List.of(new PreOrderItem(PHO, 100)), Code.PRE_ORDER_INVALID_QUANTITY);
        assertRejected(List.of(new PreOrderItem(PHO, 1), new PreOrderItem(PHO, 2)), Code.PRE_ORDER_DUPLICATE_MENU_ITEM);
        assertRejected(IntStream.range(0, 31).mapToObj(i -> new PreOrderItem(UUID.randomUUID(), 1)).toList(),
                Code.PRE_ORDER_TOO_MANY_ITEMS);
        verifyNoInteractions(serviceSettingsPort, menuPort, reservationPort);
    }

    @Test
    void rejectsSubtotalBelowTheRestaurantMinimum() {
        givenPreOrder(PreOrderMode.PAY_AT_RESTAURANT, new BigDecimal("100000"));

        assertRejected(List.of(new PreOrderItem(PHO, 1)), Code.PRE_ORDER_BELOW_MIN_SUBTOTAL);
    }

    @Test
    void sameKeyAndItemsReplaysWhileDifferentItemsConflict() {
        givenPreOrder(PreOrderMode.PAY_AT_RESTAURANT, null);
        var first = service.create(command("replay", List.of(new PreOrderItem(PHO, 2))));
        when(reservationPort.findByIdempotencyKey("replay")).thenReturn(Optional.of(first.reservation()));

        var replay = service.create(command("replay", List.of(new PreOrderItem(PHO, 2))));

        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(replay.reservation().id()).isEqualTo(first.reservation().id());
        verify(preOrderPort).create(any());
        assertThatThrownBy(() -> service.create(command("replay", List.of(new PreOrderItem(PHO, 3)))))
                .isInstanceOf(ReservationIdempotencyConflictException.class);
        assertThatThrownBy(() -> service.create(command("replay", List.of())))
                .isInstanceOf(ReservationIdempotencyConflictException.class);
    }

    private void assertRejected(List<PreOrderItem> items, Code code) {
        assertThatThrownBy(() -> service.create(command("rejected-" + code, items)))
                .isInstanceOfSatisfying(PreOrderException.class, error -> assertThat(error.code()).isEqualTo(code));
        verify(preOrderPort, never()).create(any());
    }

    private void givenPreOrder(PreOrderMode mode, BigDecimal minSubtotal) {
        when(serviceSettingsPort.findByRestaurantId(RESTAURANT_ID))
                .thenReturn(Optional.of(new RestaurantServiceSettings(RESTAURANT_ID, mode, minSubtotal, false, "A", 3, false)));
    }

    private CreateReservationCommand command(String key, List<PreOrderItem> items) {
        return new CreateReservationCommand(
                key, "anan-saigon", "2026-10-05", "18:30", 2, "Minh Lam", "0900000000", null, null, "no onion", items);
    }

    private OwnerMenu.Item menuItem(UUID id, String name, String price, boolean available) {
        return new OwnerMenu.Item(id, null, name, null, new BigDecimal(price), "VND", null, available);
    }
}
