package com.sibang.hankki.waitlist.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Staff queue screen of the caller's own restaurant (OWNER or STAFF). */
@RestController
@RequestMapping("/api/owner/waitlist")
public class OwnerWaitlistController {

    private final WaitlistUseCase useCase;

    public OwnerWaitlistController(WaitlistUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping
    public StaffQueueResponse queue(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @AuthenticationPrincipal SessionUser user) {
        var queue = useCase.staffQueue(user.restaurantId(), date);
        return new StaffQueueResponse(queue.serviceDate(), queue.enabled(), queue.maxCalls(),
                queue.entries().stream().map(StaffEntryResponse::from).toList());
    }

    @PostMapping("/entries/{id}/call")
    public StaffEntryResponse call(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return StaffEntryResponse.from(useCase.call(id, user.restaurantId(), user.id()));
    }

    @PostMapping("/entries/{id}/seat")
    public StaffEntryResponse seat(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return StaffEntryResponse.from(useCase.seat(id, user.restaurantId(), user.id()));
    }

    @PostMapping("/entries/{id}/no-show")
    public StaffEntryResponse noShow(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return StaffEntryResponse.from(useCase.noShow(id, user.restaurantId(), user.id()));
    }

    @PostMapping("/entries/{id}/cancel")
    public StaffEntryResponse cancel(
            @PathVariable UUID id,
            @RequestBody(required = false) CancelRequest request,
            @AuthenticationPrincipal SessionUser user) {
        return StaffEntryResponse.from(useCase.cancel(
                id, user.restaurantId(), user.id(), request == null ? null : request.reason()));
    }

    public record CancelRequest(String reason) {
    }

    public record StaffQueueResponse(
            LocalDate serviceDate, boolean enabled, int maxCalls, List<StaffEntryResponse> entries) {
    }

    public record StaffEntryResponse(
            UUID id,
            WaitlistEntryResponse.RestaurantRef restaurant,
            String queueNumber,
            int partySize,
            String registrationMethod,
            String status,
            Instant createdAt,
            Instant calledAt,
            int partiesAhead,
            String customerName,
            String customerPhone,
            int callCount,
            Instant seatedAt,
            Instant closedAt,
            String cancelReason,
            UUID reservationId) {

        static StaffEntryResponse from(WaitlistEntry entry) {
            WaitlistEntryResponse base = WaitlistEntryResponse.from(entry);
            return new StaffEntryResponse(base.id(), base.restaurant(), base.queueNumber(), base.partySize(),
                    base.registrationMethod(), base.status(), base.createdAt(), base.calledAt(), base.partiesAhead(),
                    entry.customerName(), entry.customerPhone(), entry.callCount(), entry.seatedAt(),
                    entry.closedAt(), entry.cancelReason(), entry.reservationId());
        }
    }
}
