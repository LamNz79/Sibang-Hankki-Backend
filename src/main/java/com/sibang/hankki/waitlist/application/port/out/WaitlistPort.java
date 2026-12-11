package com.sibang.hankki.waitlist.application.port.out;

import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.model.WaitlistRestaurant;
import com.sibang.hankki.waitlist.application.model.WaitlistSettings;
import com.sibang.hankki.waitlist.domain.model.WaitlistEventType;
import com.sibang.hankki.waitlist.domain.model.WaitlistRegistrationMethod;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface WaitlistPort {

    Optional<WaitlistRestaurant> findRestaurantBySlug(String slug);

    Optional<WaitlistRestaurant> findRestaurantById(UUID restaurantId);

    WaitlistSettings findSettings(UUID restaurantId);

    /** Locks the restaurant's service settings row (FOR UPDATE) to serialize sequence allocation. */
    WaitlistSettings lockSettings(UUID restaurantId);

    Optional<Member> findActiveCustomer(UUID userId);

    Optional<WaitlistEntry> findByIdempotencyKey(String idempotencyKey);

    boolean hasActiveEntry(UUID restaurantId, LocalDate serviceDate, String phone, UUID customerId);

    int nextSequence(UUID restaurantId, LocalDate serviceDate);

    void insert(NewEntry entry);

    Optional<WaitlistEntry> findById(UUID entryId);

    /** Locks the entry row (FOR UPDATE) and returns it. */
    Optional<WaitlistEntry> lockById(UUID entryId);

    /** Writes the mutable columns (reservation_id included) if the version still matches; bumps the version. */
    boolean update(WaitlistEntry entry);

    void appendEvent(UUID entryId, WaitlistEventType type, UUID actorUserId, Map<String, Object> metadata);

    List<WaitlistEntry> findByRestaurantAndDay(UUID restaurantId, LocalDate serviceDate);

    int countWaiting(UUID restaurantId, LocalDate serviceDate);

    /** activeOnly: WAITING/CALLED entries of each restaurant's current service day. */
    List<WaitlistEntry> findByCustomer(UUID customerId, boolean activeOnly, Instant now);

    record Member(UUID id, String phone) {
    }

    record NewEntry(
            UUID id, UUID restaurantId, LocalDate serviceDate, int sequence, String queueNumber, int partySize,
            WaitlistRegistrationMethod method, UUID customerId, String guestName, String customerPhone,
            String idempotencyKey,
            String requestFingerprint, Instant createdAt) {
    }
}
