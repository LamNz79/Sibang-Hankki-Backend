package com.sibang.hankki.waitlist.adapter.in.web;

import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import java.time.Instant;
import java.util.UUID;

/** WaitlistEntryRecord in the frontend contract, plus partiesAhead. */
public record WaitlistEntryResponse(
        UUID id,
        RestaurantRef restaurant,
        String queueNumber,
        int partySize,
        String registrationMethod,
        String status,
        Instant createdAt,
        Instant calledAt,
        int partiesAhead) {

    public record RestaurantRef(UUID id, String slug, String name) {
    }

    static WaitlistEntryResponse from(WaitlistEntry entry) {
        return new WaitlistEntryResponse(
                entry.id(), new RestaurantRef(entry.restaurantId(), entry.restaurantSlug(), entry.restaurantName()),
                entry.queueNumber(), entry.partySize(), entry.registrationMethod().name(), entry.status().name(),
                entry.createdAt(), entry.calledAt(), entry.partiesAhead());
    }
}
