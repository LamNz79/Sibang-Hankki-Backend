package com.sibang.hankki.waitlist.application;

import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase.SeatedWalkInCommand;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.waitlist.application.exception.WaitlistException;
import com.sibang.hankki.waitlist.application.exception.WaitlistException.Code;
import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.model.WaitlistRestaurant;
import com.sibang.hankki.waitlist.application.model.WaitlistSettings;
import com.sibang.hankki.waitlist.application.port.in.MemberTokenUseCase;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase;
import com.sibang.hankki.waitlist.application.port.out.WaitlistPort;
import com.sibang.hankki.waitlist.domain.model.WaitlistEventType;
import com.sibang.hankki.waitlist.domain.model.WaitlistRegistrationMethod;
import com.sibang.hankki.waitlist.domain.model.WaitlistStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WaitlistService implements WaitlistUseCase {

    private static final int MAX_PARTY_SIZE = 20;
    private static final int MAX_CANCEL_REASON = 500;
    private static final int MAX_NAME = 120;
    private static final Logger log = LoggerFactory.getLogger(WaitlistService.class);

    private final WaitlistPort port;
    private final MemberTokenUseCase memberTokens;
    private final OwnerReservationCommandUseCase reservations;
    private final Clock clock;

    public WaitlistService(
            WaitlistPort port, MemberTokenUseCase memberTokens, OwnerReservationCommandUseCase reservations,
            Clock clock) {
        this.port = port;
        this.memberTokens = memberTokens;
        this.reservations = reservations;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VenueSummary venueSummary(String slug, UUID actorRestaurantId) {
        WaitlistRestaurant restaurant = ownRestaurant(slug, actorRestaurantId);
        LocalDate today = today(restaurant);
        return new VenueSummary(restaurant, port.findSettings(restaurant.id()).enabled(), today,
                port.countWaiting(restaurant.id(), today));
    }

    @Override
    @Transactional
    public RegistrationResult register(
            String slug, UUID actorUserId, UUID actorRestaurantId, RegistrationCommand command) {
        WaitlistRestaurant restaurant = ownRestaurant(slug, actorRestaurantId);
        if (command == null || command.idempotencyKey() == null || command.idempotencyKey().isBlank()
                || command.idempotencyKey().length() > 255) {
            throw invalid("idempotencyKey is required (at most 255 characters)");
        }
        if (command.partySize() == null || command.partySize() < 1 || command.partySize() > MAX_PARTY_SIZE) {
            throw invalid("partySize must be between 1 and " + MAX_PARTY_SIZE);
        }
        WaitlistRegistrationMethod method = method(command.method());
        String phone = method == WaitlistRegistrationMethod.PHONE ? normalizePhone(command.phone()) : null;
        // Members show their account name, so a typed name only counts for PHONE.
        String guestName = method == WaitlistRegistrationMethod.PHONE ? guestName(command.customerName()) : null;
        if (method == WaitlistRegistrationMethod.MEMBER_QR
                && (command.memberToken() == null || command.memberToken().isBlank())) {
            throw new WaitlistException(Code.WAITLIST_MEMBER_TOKEN_INVALID, "memberToken is required");
        }
        // The tablet resends the same body on retry, so the raw token is part of the payload fingerprint.
        // The name is appended only when present so fingerprints of name-less requests stay unchanged.
        String fingerprint = sha256(String.join("|", restaurant.id().toString(), method.name(),
                command.partySize().toString(), phone != null ? phone : command.memberToken())
                + (guestName == null ? "" : "|" + guestName));

        // Serializes every registration of this restaurant, including same-key retries.
        WaitlistSettings settings = port.lockSettings(restaurant.id());
        var previous = port.findByIdempotencyKey(command.idempotencyKey());
        if (previous.isPresent()) {
            if (!previous.get().requestFingerprint().equals(fingerprint)) {
                throw new WaitlistException(Code.WAITLIST_IDEMPOTENCY_CONFLICT,
                        "idempotencyKey was already used with a different request");
            }
            return new RegistrationResult(previous.get(), true);
        }
        if (!settings.enabled()) {
            throw new WaitlistException(Code.WAITLIST_DISABLED, "Waitlist is not enabled for this restaurant");
        }

        UUID customerId = null;
        if (method == WaitlistRegistrationMethod.MEMBER_QR) {
            var member = memberTokens.verify(command.memberToken())
                    .flatMap(port::findActiveCustomer)
                    .orElseThrow(() -> new WaitlistException(
                            Code.WAITLIST_MEMBER_TOKEN_INVALID, "Member token is invalid or expired"));
            customerId = member.id();
            phone = member.phone() == null || member.phone().isBlank() ? null : member.phone();
        }

        LocalDate today = today(restaurant);
        if (port.hasActiveEntry(restaurant.id(), today, phone, customerId)) {
            throw new WaitlistException(Code.WAITLIST_ALREADY_QUEUED, "This guest already has an active ticket today");
        }
        int sequence = port.nextSequence(restaurant.id(), today);
        UUID id = UUID.randomUUID();
        port.insert(new WaitlistPort.NewEntry(id, restaurant.id(), today, sequence,
                "%s-%03d".formatted(settings.queuePrefix(), sequence), command.partySize(), method, customerId,
                guestName, phone, command.idempotencyKey(), fingerprint, clock.instant()));
        port.appendEvent(id, WaitlistEventType.REGISTERED, actorUserId, Map.of("method", method.name()));
        return new RegistrationResult(port.findById(id).orElseThrow(), false);
    }

    @Override
    @Transactional(readOnly = true)
    public WaitlistEntry customerEntry(UUID entryId, UUID customerId) {
        return port.findById(entryId)
                .filter(entry -> customerId.equals(entry.customerId()))
                .orElseThrow(WaitlistService::notFound);
    }

    @Override
    @Transactional
    public WaitlistEntry customerCancel(UUID entryId, UUID customerId) {
        WaitlistEntry entry = port.lockById(entryId)
                .filter(e -> customerId.equals(e.customerId()))
                .orElseThrow(WaitlistService::notFound);
        return cancel(entry, customerId, null, "CUSTOMER");
    }

    @Override
    @Transactional(readOnly = true)
    public List<WaitlistEntry> customerEntries(UUID customerId, boolean activeOnly) {
        return port.findByCustomer(customerId, activeOnly, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public StaffQueue staffQueue(UUID restaurantId, LocalDate date) {
        WaitlistRestaurant restaurant = port.findRestaurantById(restaurantId).orElseThrow(WaitlistService::notFound);
        LocalDate day = date == null ? today(restaurant) : date;
        WaitlistSettings settings = port.findSettings(restaurantId);
        return new StaffQueue(day, settings.enabled(), settings.maxCalls(),
                port.findByRestaurantAndDay(restaurantId, day));
    }

    @Override
    @Transactional
    public WaitlistEntry call(UUID entryId, UUID restaurantId, UUID actorUserId) {
        WaitlistEntry entry = staffEntry(entryId, restaurantId);
        if (!entry.status().active()) {
            throw transition(entry, "call");
        }
        int maxCalls = port.findSettings(restaurantId).maxCalls();
        if (entry.callCount() >= maxCalls) {
            throw new WaitlistException(Code.WAITLIST_MAX_CALLS_REACHED,
                    "Already called " + entry.callCount() + " times; mark it NO_SHOW instead");
        }
        Instant now = clock.instant();
        return save(with(entry, WaitlistStatus.CALLED, entry.callCount() + 1, now, null, null, null),
                WaitlistEventType.CALLED, actorUserId, Map.of("callCount", entry.callCount() + 1));
    }

    @Override
    @Transactional
    public WaitlistEntry seat(UUID entryId, UUID restaurantId, UUID actorUserId) {
        WaitlistEntry entry = staffEntry(entryId, restaurantId);
        if (entry.status() == WaitlistStatus.SEATED) {
            return port.findById(entryId).orElseThrow();
        }
        if (!entry.status().active()) {
            throw transition(entry, "seat");
        }
        Instant now = clock.instant();
        UUID reservationId = seatedWalkIn(entry, actorUserId);
        return save(with(entry, WaitlistStatus.SEATED, entry.callCount(), entry.calledAt(), now, now, null,
                reservationId), WaitlistEventType.SEATED, actorUserId,
                reservationId == null ? Map.of() : Map.of("reservationId", reservationId.toString()));
    }

    /** Puts the seated party in today's reservations; null (seat anyway) when no walk-in can be recorded. */
    private UUID seatedWalkIn(WaitlistEntry entry, UUID actorUserId) {
        if (entry.customerPhone() == null) {
            log.warn("Waitlist entry {} seated without a walk-in reservation: no phone", entry.id());
            return null;
        }
        String name = entry.customerName() == null || entry.customerName().isBlank()
                ? "Khách " + entry.queueNumber() : entry.customerName().strip();
        return reservations.recordSeatedWalkIn(new SeatedWalkInCommand("waitlist-seat:" + entry.id(),
                        entry.restaurantId(), actorUserId, entry.customerId(),
                        name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name, entry.customerPhone(),
                        entry.partySize()))
                .map(Reservation::id)
                .orElseGet(() -> {
                    log.warn("Waitlist entry {} seated without a walk-in reservation: no active booking slot",
                            entry.id());
                    return null;
                });
    }

    @Override
    @Transactional
    public WaitlistEntry noShow(UUID entryId, UUID restaurantId, UUID actorUserId) {
        WaitlistEntry entry = staffEntry(entryId, restaurantId);
        if (entry.status() == WaitlistStatus.NO_SHOW) {
            return port.findById(entryId).orElseThrow();
        }
        if (entry.status() != WaitlistStatus.CALLED) {
            throw transition(entry, "mark no-show");
        }
        return save(with(entry, WaitlistStatus.NO_SHOW, entry.callCount(), entry.calledAt(), null,
                clock.instant(), null), WaitlistEventType.NO_SHOW, actorUserId, Map.of());
    }

    @Override
    @Transactional
    public WaitlistEntry cancel(UUID entryId, UUID restaurantId, UUID actorUserId, String reason) {
        String trimmed = reason == null || reason.isBlank() ? null : reason.strip();
        if (trimmed != null && trimmed.length() > MAX_CANCEL_REASON) {
            throw invalid("reason must be at most " + MAX_CANCEL_REASON + " characters");
        }
        return cancel(staffEntry(entryId, restaurantId), actorUserId, trimmed, "RESTAURANT");
    }

    private WaitlistEntry cancel(WaitlistEntry entry, UUID actorUserId, String reason, String by) {
        if (entry.status() == WaitlistStatus.CANCELLED) {
            return port.findById(entry.id()).orElseThrow();
        }
        if (!entry.status().active()) {
            throw transition(entry, "cancel");
        }
        return save(with(entry, WaitlistStatus.CANCELLED, entry.callCount(), entry.calledAt(), null,
                clock.instant(), reason), WaitlistEventType.CANCELLED, actorUserId,
                reason == null ? Map.of("by", by) : Map.of("by", by, "reason", reason));
    }

    private WaitlistEntry staffEntry(UUID entryId, UUID restaurantId) {
        return port.lockById(entryId)
                .filter(entry -> entry.restaurantId().equals(restaurantId))
                .orElseThrow(WaitlistService::notFound);
    }

    private WaitlistEntry save(
            WaitlistEntry changed, WaitlistEventType event, UUID actorUserId, Map<String, Object> metadata) {
        if (!port.update(changed)) {
            throw new WaitlistException(Code.WAITLIST_INVALID_TRANSITION, "The entry changed; reload and retry");
        }
        port.appendEvent(changed.id(), event, actorUserId, metadata);
        return port.findById(changed.id()).orElseThrow();
    }

    private static WaitlistEntry with(
            WaitlistEntry e, WaitlistStatus status, int callCount, Instant calledAt, Instant seatedAt,
            Instant closedAt, String cancelReason) {
        return with(e, status, callCount, calledAt, seatedAt, closedAt, cancelReason, e.reservationId());
    }

    private static WaitlistEntry with(
            WaitlistEntry e, WaitlistStatus status, int callCount, Instant calledAt, Instant seatedAt,
            Instant closedAt, String cancelReason, UUID reservationId) {
        return new WaitlistEntry(e.id(), e.restaurantId(), e.restaurantSlug(), e.restaurantName(), e.serviceDate(),
                e.sequence(), e.queueNumber(), e.partySize(), e.registrationMethod(), e.customerId(),
                e.customerName(), e.customerPhone(), status, callCount, calledAt, seatedAt, closedAt, cancelReason,
                e.requestFingerprint(), e.version(), e.createdAt(), e.partiesAhead(), reservationId);
    }

    private WaitlistRestaurant ownRestaurant(String slug, UUID actorRestaurantId) {
        WaitlistRestaurant restaurant = port.findRestaurantBySlug(slug).orElseThrow(WaitlistService::notFound);
        if (!restaurant.id().equals(actorRestaurantId)) {
            throw new WaitlistException(Code.WAITLIST_FORBIDDEN, "Not your restaurant");
        }
        return restaurant;
    }

    private LocalDate today(WaitlistRestaurant restaurant) {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of(restaurant.timezone()));
    }

    private static WaitlistRegistrationMethod method(String value) {
        try {
            return WaitlistRegistrationMethod.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid("method must be PHONE or MEMBER_QR");
        }
    }

    private static String guestName(String name) {
        String trimmed = name == null || name.isBlank() ? null : name.strip();
        if (trimmed != null && trimmed.length() > MAX_NAME) {
            throw invalid("customerName must be at most " + MAX_NAME + " characters");
        }
        return trimmed;
    }

    static String normalizePhone(String phone) {
        String normalized = phone == null ? "" : phone.replaceAll("[\\s.()-]", "");
        if (!normalized.matches("\\+?[0-9]{8,15}")) {
            throw invalid("phone must be 8 to 15 digits");
        }
        return normalized;
    }

    private static WaitlistException transition(WaitlistEntry entry, String action) {
        return new WaitlistException(Code.WAITLIST_INVALID_TRANSITION,
                "Cannot " + action + " an entry in status " + entry.status());
    }

    private static WaitlistException invalid(String message) {
        return new WaitlistException(Code.WAITLIST_INVALID_REQUEST, message);
    }

    private static WaitlistException notFound() {
        return new WaitlistException(Code.WAITLIST_NOT_FOUND, "Waitlist entry or restaurant not found");
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
