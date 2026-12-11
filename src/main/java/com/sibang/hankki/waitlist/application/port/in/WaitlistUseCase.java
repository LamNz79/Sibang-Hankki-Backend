package com.sibang.hankki.waitlist.application.port.in;

import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.model.WaitlistRestaurant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface WaitlistUseCase {

    VenueSummary venueSummary(String slug, UUID actorRestaurantId);

    RegistrationResult register(String slug, UUID actorUserId, UUID actorRestaurantId, RegistrationCommand command);

    WaitlistEntry customerEntry(UUID entryId, UUID customerId);

    WaitlistEntry customerCancel(UUID entryId, UUID customerId);

    List<WaitlistEntry> customerEntries(UUID customerId, boolean activeOnly);

    /** date null means today in the restaurant timezone. */
    StaffQueue staffQueue(UUID restaurantId, LocalDate date);

    WaitlistEntry call(UUID entryId, UUID restaurantId, UUID actorUserId);

    WaitlistEntry seat(UUID entryId, UUID restaurantId, UUID actorUserId);

    WaitlistEntry noShow(UUID entryId, UUID restaurantId, UUID actorUserId);

    WaitlistEntry cancel(UUID entryId, UUID restaurantId, UUID actorUserId, String reason);

    record RegistrationCommand(
            String idempotencyKey, Integer partySize, String method, String phone, String memberToken,
            String customerName) {
    }

    record RegistrationResult(WaitlistEntry entry, boolean idempotentReplay) {
    }

    record VenueSummary(WaitlistRestaurant restaurant, boolean enabled, LocalDate serviceDate, int waitingParties) {
    }

    record StaffQueue(LocalDate serviceDate, boolean enabled, int maxCalls, List<WaitlistEntry> entries) {
    }
}
