package com.sibang.hankki.restaurant.application.model;

import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import java.util.UUID;

public record RestaurantServiceSettings(
        UUID restaurantId,
        PreOrderMode preOrderMode,
        BigDecimal preOrderMinSubtotal,
        boolean waitlistEnabled,
        String waitlistQueuePrefix,
        int waitlistMaxCalls) {

    public static RestaurantServiceSettings defaults(UUID restaurantId) {
        return new RestaurantServiceSettings(restaurantId, PreOrderMode.DISABLED, null, false, "A", 3);
    }

    public boolean preOrderEnabled() {
        return preOrderMode != PreOrderMode.DISABLED;
    }
}
