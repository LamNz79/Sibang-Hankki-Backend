package com.sibang.hankki.restaurant.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.application.port.in.RestaurantServiceSettingsUseCase;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/owner/settings/services")
public class OwnerServiceSettingsController {

    private final RestaurantServiceSettingsUseCase useCase;

    public OwnerServiceSettingsController(RestaurantServiceSettingsUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping
    public ServiceSettingsResponse get(@AuthenticationPrincipal SessionUser user) {
        return ServiceSettingsResponse.from(useCase.get(user.restaurantId()));
    }

    /**
     * Owners may change the minimum subtotal and the waitlist prefix / max calls;
     * preOrderMode and waitlistEnabled are admin-only and ignored here.
     */
    @PutMapping
    public ServiceSettingsResponse update(
            @RequestBody OwnerServiceSettingsRequest request, @AuthenticationPrincipal SessionUser user) {
        return ServiceSettingsResponse.from(useCase.updateForOwner(
                user.restaurantId(), user.id(), request.preOrderMinSubtotal(),
                request.waitlistQueuePrefix(), request.waitlistMaxCalls()));
    }

    public record OwnerServiceSettingsRequest(
            BigDecimal preOrderMinSubtotal, String waitlistQueuePrefix, Integer waitlistMaxCalls) {
    }

    public record ServiceSettingsResponse(
            PreOrderMode preOrderMode,
            boolean preOrderEnabled,
            BigDecimal preOrderMinSubtotal,
            boolean waitlistEnabled,
            String waitlistQueuePrefix,
            int waitlistMaxCalls,
            boolean platformCouponsEnabled) {

        public static ServiceSettingsResponse from(RestaurantServiceSettings settings) {
            return new ServiceSettingsResponse(
                    settings.preOrderMode(), settings.preOrderEnabled(), settings.preOrderMinSubtotal(),
                    settings.waitlistEnabled(), settings.waitlistQueuePrefix(), settings.waitlistMaxCalls(),
                    settings.platformCouponsEnabled());
        }
    }
}
