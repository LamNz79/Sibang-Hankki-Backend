package com.sibang.hankki.waitlist.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.waitlist.application.model.WaitlistRestaurant;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase.RegistrationCommand;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Venue tablet, logged in with an OWNER or STAFF account of the restaurant in the path. */
@RestController
@RequestMapping("/api/venue/restaurants/{slug}/waitlist")
public class VenueWaitlistController {

    private final WaitlistUseCase useCase;

    public VenueWaitlistController(WaitlistUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping
    public VenueSummaryResponse summary(@PathVariable String slug, @AuthenticationPrincipal SessionUser user) {
        var summary = useCase.venueSummary(slug, user.restaurantId());
        WaitlistRestaurant r = summary.restaurant();
        return new VenueSummaryResponse(
                new RestaurantResponse(r.id(), r.slug(), r.name(), r.cuisineType(), r.citySlug(), r.cityName()),
                summary.enabled(), summary.serviceDate(), summary.waitingParties());
    }

    @PostMapping("/entries")
    public ResponseEntity<WaitlistEntryResponse> register(
            @PathVariable String slug,
            @RequestBody RegistrationRequest request,
            @AuthenticationPrincipal SessionUser user) {
        var result = useCase.register(slug, user.id(), user.restaurantId(), request == null ? null
                : new RegistrationCommand(request.idempotencyKey(), request.partySize(), request.method(),
                        request.phone(), request.memberToken(), request.customerName()));
        return ResponseEntity.status(result.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(WaitlistEntryResponse.from(result.entry()));
    }

    public record RegistrationRequest(
            String idempotencyKey, Integer partySize, String method, String phone, String memberToken,
            String customerName) {
    }

    public record VenueSummaryResponse(
            RestaurantResponse restaurant, boolean enabled, LocalDate serviceDate, int waitingParties) {
    }

    public record RestaurantResponse(
            UUID id, String slug, String name, String cuisineType, String citySlug, String cityName) {
    }
}
