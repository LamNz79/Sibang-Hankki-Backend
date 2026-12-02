package com.sibang.hankki.restaurant.application;

import com.sibang.hankki.restaurant.application.exception.BookingSettingsNotConfiguredException;
import com.sibang.hankki.restaurant.application.exception.InvalidBookingRequestException;
import com.sibang.hankki.restaurant.application.exception.RestaurantNotFoundException;
import com.sibang.hankki.restaurant.application.model.RestaurantAvailabilityResponse;
import com.sibang.hankki.restaurant.application.model.RestaurantAvailabilityResponse.NextAvailable;
import com.sibang.hankki.restaurant.application.port.in.RestaurantAvailabilityUseCase;
import com.sibang.hankki.restaurant.application.port.out.BookingSettings;
import com.sibang.hankki.restaurant.application.port.out.BookingSettingsPort;
import com.sibang.hankki.restaurant.application.port.out.BookingSlotPort;
import com.sibang.hankki.restaurant.application.port.out.RestaurantCatalogPort;
import com.sibang.hankki.restaurant.application.port.out.RestaurantData;
import com.sibang.hankki.restaurant.domain.booking.BookingPolicy;
import com.sibang.hankki.restaurant.domain.booking.BookingRuleViolationException;
import com.sibang.hankki.restaurant.domain.booking.BookingSlotCapacity;
import com.sibang.hankki.restaurant.domain.booking.BookingTime;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class RestaurantAvailabilityService implements RestaurantAvailabilityUseCase {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final int NEXT_AVAILABLE_MAX_DAYS = 7;

    private final RestaurantCatalogPort restaurantCatalogPort;
    private final BookingSettingsPort bookingSettingsPort;
    private final BookingSlotPort bookingSlotPort;
    private final Clock clock;

    public RestaurantAvailabilityService(
            RestaurantCatalogPort restaurantCatalogPort,
            BookingSettingsPort bookingSettingsPort,
            BookingSlotPort bookingSlotPort,
            Clock clock) {
        this.restaurantCatalogPort = restaurantCatalogPort;
        this.bookingSettingsPort = bookingSettingsPort;
        this.bookingSlotPort = bookingSlotPort;
        this.clock = clock;
    }

    @Override
    public RestaurantAvailabilityResponse availability(String slug, String dateValue, int partySize) {
        LocalDate date = parseDate(dateValue);
        RestaurantData restaurant = restaurantCatalogPort.findActiveRestaurantBySlug(slug)
                .orElseThrow(RestaurantNotFoundException::new);
        ZoneId timeZone = restaurantTimeZone(restaurant.timezone());
        LocalDate today = LocalDate.now(clock.withZone(timeZone));
        validateBasicRequest(date, today, partySize);

        UUID restaurantId = restaurant.id();
        BookingSettings settings = bookingSettingsPort.findByRestaurantId(restaurantId)
                .orElseThrow(BookingSettingsNotConfiguredException::new);
        BookingPolicy policy = BookingDomainMapper.policy(settings);
        validateAvailabilityRequest(policy, date, today, partySize);

        boolean online = policy.supportsOnlineAvailability(partySize);
        List<String> slots = online
                ? availableSlots(restaurantId, date, date.plusDays(1), timeZone, policy, partySize).stream()
                        .map(slot -> TIME.format(slot.startsAt().atZone(timeZone)))
                        .toList()
                : List.of();
        NextAvailable nextAvailable = online && slots.isEmpty()
                ? nextAvailable(restaurantId, date, today, timeZone, policy, partySize)
                : null;
        return new RestaurantAvailabilityResponse(
                slug,
                date.toString(),
                partySize,
                slots,
                policy.requiresRestaurantConfirmation(partySize),
                nextAvailable);
    }

    private NextAvailable nextAvailable(
            UUID restaurantId, LocalDate date, LocalDate today, ZoneId timeZone, BookingPolicy policy, int partySize) {
        LocalDate lastDate = date.plusDays(NEXT_AVAILABLE_MAX_DAYS);
        LocalDate lastBookableDate = today.plusDays(policy.bookingWindowDays() - 1L);
        if (lastBookableDate.isBefore(lastDate)) {
            lastDate = lastBookableDate;
        }
        if (!lastDate.isAfter(date)) {
            return null;
        }
        return availableSlots(restaurantId, date.plusDays(1), lastDate.plusDays(1), timeZone, policy, partySize)
                .stream()
                .map(BookingSlotCapacity::startsAt)
                .min(Comparator.naturalOrder())
                .map(instant -> instant.atZone(timeZone))
                .map(startsAt -> new NextAvailable(startsAt.toLocalDate().toString(), TIME.format(startsAt)))
                .orElse(null);
    }

    private List<BookingSlotCapacity> availableSlots(
            UUID restaurantId, LocalDate from, LocalDate toExclusive, ZoneId timeZone, BookingPolicy policy,
            int partySize) {
        Instant start = from.atStartOfDay(timeZone).toInstant();
        Instant end = toExclusive.atStartOfDay(timeZone).toInstant();
        Instant now = Instant.now(clock);
        List<BookingSlotCapacity> capacities = bookingSlotPort.findSlotCapacities(restaurantId, start, end);
        return policy.availableSlots(capacities, partySize).stream()
                .filter(slot -> slot.startsAt().isAfter(now))
                .toList();
    }

    private ZoneId restaurantTimeZone(String value) {
        try {
            return BookingTime.restaurantTimeZone(value);
        } catch (BookingRuleViolationException exception) {
            throw new InvalidBookingRequestException(exception.getMessage(), exception);
        }
    }

    private void validateBasicRequest(LocalDate date, LocalDate today, int partySize) {
        try {
            BookingPolicy.validateBasicRequest(date, today, partySize);
        } catch (BookingRuleViolationException exception) {
            throw new InvalidBookingRequestException(exception.getMessage(), exception);
        }
    }

    private void validateAvailabilityRequest(BookingPolicy policy, LocalDate date, LocalDate today, int partySize) {
        try {
            policy.validateAvailabilityRequest(date, today, partySize);
        } catch (BookingRuleViolationException exception) {
            throw new InvalidBookingRequestException(exception.getMessage(), exception);
        }
    }

    private LocalDate parseDate(String dateValue) {
        if (dateValue == null || !dateValue.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw new InvalidBookingRequestException("Invalid date");
        }
        try {
            return LocalDate.parse(dateValue, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException exception) {
            throw new InvalidBookingRequestException("Invalid date", exception);
        }
    }
}
