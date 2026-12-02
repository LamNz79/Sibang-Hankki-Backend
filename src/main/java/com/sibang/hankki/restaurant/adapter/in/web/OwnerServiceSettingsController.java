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

    /** Owners may only change the minimum subtotal; preOrderMode is admin-only and ignored here. */
    @PutMapping
    public ServiceSettingsResponse update(
            @RequestBody OwnerServiceSettingsRequest request, @AuthenticationPrincipal SessionUser user) {
        return ServiceSettingsResponse.from(
                useCase.updateMinSubtotal(user.restaurantId(), user.id(), request.preOrderMinSubtotal()));
    }

    public record OwnerServiceSettingsRequest(BigDecimal preOrderMinSubtotal) {
    }

    public record ServiceSettingsResponse(
            PreOrderMode preOrderMode, boolean preOrderEnabled, BigDecimal preOrderMinSubtotal) {

        public static ServiceSettingsResponse from(RestaurantServiceSettings settings) {
            return new ServiceSettingsResponse(
                    settings.preOrderMode(), settings.preOrderEnabled(), settings.preOrderMinSubtotal());
        }
    }
}
