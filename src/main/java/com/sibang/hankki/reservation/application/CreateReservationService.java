package com.sibang.hankki.reservation.application;

import com.sibang.hankki.reservation.application.exception.InvalidReservationRequestException;
import com.sibang.hankki.reservation.application.exception.ReservationBookingSettingsNotConfiguredException;
import com.sibang.hankki.reservation.application.exception.ReservationCapacityUnavailableException;
import com.sibang.hankki.reservation.application.exception.ReservationIdempotencyConflictException;
import com.sibang.hankki.reservation.application.exception.ReservationNotFoundException;
import com.sibang.hankki.reservation.application.exception.ReservationSlotNotFoundException;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand.PreOrderItem;
import com.sibang.hankki.reservation.application.port.in.CreateReservationResult;
import com.sibang.hankki.reservation.application.port.in.CreateReservationUseCase;
import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase.PreOrderView;
import com.sibang.hankki.reservation.application.port.out.ReservationEventPersistencePort;
import com.sibang.hankki.reservation.application.port.out.ReservationPersistencePort;
import com.sibang.hankki.reservation.application.port.out.ReservationPreOrderPersistencePort;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.reservation.domain.model.ReservationEvent;
import com.sibang.hankki.reservation.domain.model.ReservationEventType;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrder;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrderStatus;
import com.sibang.hankki.reservation.domain.model.ReservationStatus;
import com.sibang.hankki.reservation.domain.model.VisitStatus;
import com.sibang.hankki.restaurant.application.BookingDomainMapper;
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
import com.sibang.hankki.restaurant.domain.booking.BookingPolicy;
import com.sibang.hankki.restaurant.domain.booking.BookingRuleViolationException;
import com.sibang.hankki.restaurant.domain.booking.BookingTime;
import com.sibang.hankki.user.application.exception.CustomerProfileNotFoundException;
import com.sibang.hankki.user.application.port.in.CustomerProfileUseCase;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreateReservationService implements CreateReservationUseCase {

    /** Full Vietnamese number, or an international one with + or 00. Mirrors isValidPhone in the web app. */
    private static final Pattern PHONE = Pattern.compile(
            "(0|(\\+|00)?840?)[1-9]\\d{8,9}|(\\+|00)(?!84)[1-9]\\d{7,14}");

    private static final int MAX_PRE_ORDER_LINES = 30;

    private final RestaurantCatalogPort restaurantCatalogPort;
    private final BookingSettingsPort bookingSettingsPort;
    private final BookingSlotPort bookingSlotPort;
    private final ReservationPersistencePort reservationPersistencePort;
    private final ReservationEventPersistencePort reservationEventPersistencePort;
    private final CustomerProfileUseCase customerProfileUseCase;
    private final RestaurantServiceSettingsPort serviceSettingsPort;
    private final OwnerMenuPort menuPort;
    private final ReservationPreOrderPersistencePort preOrderPersistencePort;
    private final Clock clock;

    public CreateReservationService(
            RestaurantCatalogPort restaurantCatalogPort,
            BookingSettingsPort bookingSettingsPort,
            BookingSlotPort bookingSlotPort,
            ReservationPersistencePort reservationPersistencePort,
            ReservationEventPersistencePort reservationEventPersistencePort,
            CustomerProfileUseCase customerProfileUseCase,
            RestaurantServiceSettingsPort serviceSettingsPort,
            OwnerMenuPort menuPort,
            ReservationPreOrderPersistencePort preOrderPersistencePort,
            Clock clock) {
        this.restaurantCatalogPort = restaurantCatalogPort;
        this.bookingSettingsPort = bookingSettingsPort;
        this.bookingSlotPort = bookingSlotPort;
        this.reservationPersistencePort = reservationPersistencePort;
        this.reservationEventPersistencePort = reservationEventPersistencePort;
        this.customerProfileUseCase = customerProfileUseCase;
        this.serviceSettingsPort = serviceSettingsPort;
        this.menuPort = menuPort;
        this.preOrderPersistencePort = preOrderPersistencePort;
        this.clock = clock;
    }

    @Override
    @Transactional
    public CreateReservationResult create(CreateReservationCommand command) {
        return create(command, null);
    }

    @Override
    @Transactional
    public CreateReservationResult create(CreateReservationCommand command, UUID authenticatedCustomerId) {
        Objects.requireNonNull(command, "command is required");
        LocalDate date = parseDate(command.date());
        LocalTime time = parseTime(command.time());
        validateRequired(command);
        UUID customerId = activeCustomerId(authenticatedCustomerId);
        validatePreOrderItems(command.preOrderItems());
        String fingerprint = fingerprint(command, customerId);

        reservationPersistencePort.lockIdempotencyKey(command.idempotencyKey());
        Reservation previous = reservationPersistencePort.findByIdempotencyKey(command.idempotencyKey()).orElse(null);
        if (previous != null) {
            if (!previous.requestFingerprint().equals(fingerprint)) {
                throw new ReservationIdempotencyConflictException();
            }
            RestaurantData restaurant = restaurantCatalogPort.findRestaurantById(previous.restaurantId())
                    .orElseThrow(() -> new ReservationNotFoundException(command.restaurantSlug()));
            restaurantTimeZone(restaurant.timezone());
            return new CreateReservationResult(
                    previous,
                    command.restaurantSlug(),
                    restaurant.timezone(),
                    date,
                    time,
                    previous.status() == ReservationStatus.PENDING,
                    true,
                    null,
                    preOrderPersistencePort.findByReservationId(previous.id()).map(PreOrderView::from).orElse(null));
        }

        RestaurantData restaurant = restaurantCatalogPort.findActiveRestaurantBySlug(command.restaurantSlug())
                .orElseThrow(() -> new ReservationNotFoundException(command.restaurantSlug()));
        ZoneId timeZone = restaurantTimeZone(restaurant.timezone());
        LocalDate today = LocalDate.now(clock.withZone(timeZone));
        validateBasicRequest(date, today, command.partySize());
        BookingSettings settings = bookingSettingsPort.findByRestaurantId(restaurant.id())
                .orElseThrow(() -> new ReservationBookingSettingsNotConfiguredException(restaurant.slug()));
        BookingPolicy policy = BookingDomainMapper.policy(settings);
        validatePolicy(policy, date, today, command.partySize());
        if (!policy.supportsOnlineAvailability(command.partySize())) {
            throw new InvalidReservationRequestException("partySize exceeds the maximum online party size");
        }
        PricedPreOrder pricedPreOrder = priceList(restaurant.id(), command.preOrderItems());

        Instant startsAt = date.atTime(time).atZone(timeZone).toInstant();
        if (!startsAt.isAfter(Instant.now(clock))) {
            throw new InvalidReservationRequestException("Reservation time must be in the future");
        }
        BookingSlotData slot = bookingSlotPort.findByRestaurantIdAndStartsAt(restaurant.id(), startsAt)
                .orElseThrow(ReservationSlotNotFoundException::new);
        boolean requiresConfirmation = policy.requiresRestaurantConfirmation(command.partySize());
        ReservationStatus status = requiresConfirmation ? ReservationStatus.PENDING : ReservationStatus.CONFIRMED;
        if (status == ReservationStatus.CONFIRMED
                && !bookingSlotPort.reserveCapacity(slot.id(), command.partySize())) {
            throw new ReservationCapacityUnavailableException();
        }

        Instant now = Instant.now(clock);
        String managementToken = customerId == null ? ReservationToken.generate() : null;
        Reservation reservation = new Reservation(
                UUID.randomUUID(),
                newReference(),
                command.idempotencyKey(),
                fingerprint,
                restaurant.id(),
                slot.id(),
                customerId,
                command.customerName(),
                command.customerEmail(),
                command.customerPhone(),
                startsAt,
                slot.endsAt(),
                command.partySize(),
                status,
                false,
                status == ReservationStatus.CONFIRMED ? VisitStatus.EXPECTED : null,
                command.specialRequest(),
                command.preOrderNote(),
                managementToken == null ? null : ReservationToken.hash(managementToken),
                null,
                null,
                null,
                0,
                now,
                now);
        Reservation saved = reservationPersistencePort.save(reservation);
        appendEvent(saved, ReservationEventType.REQUESTED, fingerprint, now);
        if (status == ReservationStatus.CONFIRMED) {
            appendEvent(saved, ReservationEventType.CONFIRMED, fingerprint, now.plusNanos(1_000));
        }
        ReservationPreOrder preOrder = null;
        if (pricedPreOrder != null) {
            preOrder = new ReservationPreOrder(
                    UUID.randomUUID(), saved.id(), restaurant.id(), ReservationPreOrderStatus.SUBMITTED,
                    ReservationPreOrder.PAY_AT_RESTAURANT, pricedPreOrder.subtotal(), pricedPreOrder.currency(),
                    null, null, null, 0, pricedPreOrder.items());
            preOrderPersistencePort.create(preOrder);
            appendEvent(saved, ReservationEventType.PRE_ORDER_SUBMITTED, fingerprint, now.plusNanos(2_000));
        }
        return new CreateReservationResult(
                saved, restaurant.slug(), restaurant.timezone(), date, time,
                requiresConfirmation, false, managementToken, PreOrderView.from(preOrder));
    }

    private void validatePreOrderItems(List<PreOrderItem> items) {
        if (items.size() > MAX_PRE_ORDER_LINES) {
            throw new PreOrderException(Code.PRE_ORDER_TOO_MANY_ITEMS,
                    "preOrderItems must have at most " + MAX_PRE_ORDER_LINES + " lines");
        }
        Set<UUID> menuIds = new HashSet<>();
        for (PreOrderItem item : items) {
            if (item == null || item.menuId() == null) {
                throw new PreOrderException(Code.PRE_ORDER_MENU_ITEM_NOT_FOUND, "menuId is required");
            }
            if (item.quantity() < 1 || item.quantity() > 99) {
                throw new PreOrderException(Code.PRE_ORDER_INVALID_QUANTITY, "quantity must be between 1 and 99");
            }
            if (!menuIds.add(item.menuId())) {
                throw new PreOrderException(Code.PRE_ORDER_DUPLICATE_MENU_ITEM, "menuId must not repeat");
            }
        }
    }

    /** Prices come from the menu table only; the client sends ids and quantities. */
    private PricedPreOrder priceList(UUID restaurantId, List<PreOrderItem> items) {
        if (items.isEmpty()) {
            return null;
        }
        RestaurantServiceSettings services = serviceSettingsPort.findByRestaurantId(restaurantId)
                .orElseGet(() -> RestaurantServiceSettings.defaults(restaurantId));
        if (!services.preOrderEnabled()) {
            throw new PreOrderException(Code.PRE_ORDER_DISABLED, "This restaurant does not accept pre-orders");
        }
        Map<UUID, OwnerMenu.Item> menu = new HashMap<>();
        menuPort.findAll(restaurantId).items().forEach(item -> menu.put(item.id(), item));
        List<ReservationPreOrder.Item> lines = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        String currency = null;
        for (PreOrderItem item : items) {
            OwnerMenu.Item menuItem = menu.get(item.menuId());
            if (menuItem == null) {
                throw new PreOrderException(Code.PRE_ORDER_MENU_ITEM_NOT_FOUND,
                        "Menu item " + item.menuId() + " is not on this restaurant's menu");
            }
            if (!menuItem.available()) {
                throw new PreOrderException(Code.PRE_ORDER_MENU_ITEM_UNAVAILABLE,
                        "Menu item " + item.menuId() + " is unavailable");
            }
            if (currency != null && !currency.equals(menuItem.currency())) {
                throw new PreOrderException(Code.PRE_ORDER_CURRENCY_MISMATCH, "Menu items use different currencies");
            }
            currency = menuItem.currency();
            BigDecimal lineTotal = menuItem.price().multiply(BigDecimal.valueOf(item.quantity()));
            lines.add(new ReservationPreOrder.Item(
                    menuItem.id(), menuItem.name(), menuItem.price(), item.quantity(), lineTotal));
            subtotal = subtotal.add(lineTotal);
        }
        if (services.preOrderMinSubtotal() != null && subtotal.compareTo(services.preOrderMinSubtotal()) < 0) {
            throw new PreOrderException(Code.PRE_ORDER_BELOW_MIN_SUBTOTAL,
                    "Pre-order subtotal is below the restaurant minimum of " + services.preOrderMinSubtotal());
        }
        return new PricedPreOrder(List.copyOf(lines), subtotal, currency);
    }

    private record PricedPreOrder(List<ReservationPreOrder.Item> items, BigDecimal subtotal, String currency) {
    }

    private void appendEvent(Reservation reservation, ReservationEventType type, String fingerprint, Instant now) {
        reservationEventPersistencePort.append(new ReservationEvent(
                UUID.randomUUID(), reservation.id(), type, null, null, fingerprint, null, now));
    }

    private void validateRequired(CreateReservationCommand command) {
        if (isBlank(command.idempotencyKey()) || command.idempotencyKey().length() > 255) {
            throw new InvalidReservationRequestException("Idempotency-Key is required and must be at most 255 characters");
        }
        if (isBlank(command.restaurantSlug()) || isBlank(command.customerName()) || isBlank(command.customerPhone())) {
            throw new InvalidReservationRequestException("restaurantSlug, customerName and customerPhone are required");
        }
        if (!PHONE.matcher(command.customerPhone().replaceAll("[\\s().-]", "")).matches()) {
            throw new InvalidReservationRequestException("customerPhone must be a complete phone number");
        }
        if (command.customerName().length() > 120 || command.customerPhone().length() > 30
                || (command.customerEmail() != null && command.customerEmail().length() > 320)) {
            throw new InvalidReservationRequestException("customer input exceeds the supported length");
        }
    }

    private void validateBasicRequest(LocalDate date, LocalDate today, int partySize) {
        try {
            BookingPolicy.validateBasicRequest(date, today, partySize);
        } catch (BookingRuleViolationException exception) {
            throw new InvalidReservationRequestException(exception.getMessage());
        }
    }

    private void validatePolicy(BookingPolicy policy, LocalDate date, LocalDate today, int partySize) {
        try {
            policy.validateAvailabilityRequest(date, today, partySize);
        } catch (BookingRuleViolationException exception) {
            throw new InvalidReservationRequestException(exception.getMessage());
        }
    }

    private ZoneId restaurantTimeZone(String value) {
        try {
            return BookingTime.restaurantTimeZone(value);
        } catch (BookingRuleViolationException exception) {
            throw new InvalidReservationRequestException(exception.getMessage());
        }
    }

    private LocalDate parseDate(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw new InvalidReservationRequestException("date must be ISO YYYY-MM-DD");
        }
        try {
            return LocalDate.parse(value);
        } catch (RuntimeException exception) {
            throw new InvalidReservationRequestException("date must be ISO YYYY-MM-DD");
        }
    }

    private LocalTime parseTime(String value) {
        if (value == null || !value.matches("\\d{2}:\\d{2}")) {
            throw new InvalidReservationRequestException("time must be HH:mm");
        }
        try {
            return LocalTime.parse(value);
        } catch (RuntimeException exception) {
            throw new InvalidReservationRequestException("time must be HH:mm");
        }
    }

    private UUID activeCustomerId(UUID customerId) {
        if (customerId == null) {
            return null;
        }
        try {
            customerProfileUseCase.get(customerId);
            return customerId;
        } catch (CustomerProfileNotFoundException exception) {
            return null;
        }
    }

    private String fingerprint(CreateReservationCommand command, UUID customerId) {
        String request = value(command.restaurantSlug()) + value(command.date()) + value(command.time())
                + command.partySize() + value(command.customerName()) + value(command.customerPhone())
                + value(command.customerEmail()) + value(command.specialRequest()) + value(command.preOrderNote())
                + value(customerId == null ? null : customerId.toString());
        // Appended only when present so fingerprints of requests without pre-order items stay unchanged.
        for (PreOrderItem item : command.preOrderItems()) {
            request += "|pre-order:" + item.menuId() + "x" + item.quantity();
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(request.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private String value(String value) {
        return value == null ? "-1:" : value.length() + ":" + value;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    static String newReference() {
        return "SHK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 28).toUpperCase();
    }
}
