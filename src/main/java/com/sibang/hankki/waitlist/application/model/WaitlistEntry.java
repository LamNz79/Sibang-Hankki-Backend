package com.sibang.hankki.waitlist.application.model;

import com.sibang.hankki.waitlist.domain.model.WaitlistRegistrationMethod;
import com.sibang.hankki.waitlist.domain.model.WaitlistStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A waitlist entry as read back, joined with its restaurant and member name. */
public record WaitlistEntry(
        UUID id,
        UUID restaurantId,
        String restaurantSlug,
        String restaurantName,
        LocalDate serviceDate,
        int sequence,
        String queueNumber,
        int partySize,
        WaitlistRegistrationMethod registrationMethod,
        UUID customerId,
        String customerName,
        String customerPhone,
        WaitlistStatus status,
        int callCount,
        Instant calledAt,
        Instant seatedAt,
        Instant closedAt,
        String cancelReason,
        String requestFingerprint,
        int version,
        Instant createdAt,
        int partiesAhead,
        UUID reservationId) {
}
