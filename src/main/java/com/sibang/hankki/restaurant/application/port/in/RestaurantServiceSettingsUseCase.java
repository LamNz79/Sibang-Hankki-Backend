package com.sibang.hankki.restaurant.application.port.in;

import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import java.util.UUID;

public interface RestaurantServiceSettingsUseCase {

    RestaurantServiceSettings get(UUID restaurantId);

    /**
     * Owner scope: the pre-order minimum subtotal and the waitlist queue prefix / max calls.
     * A null waitlist value keeps the current one.
     */
    RestaurantServiceSettings updateForOwner(
            UUID restaurantId, UUID actorUserId, BigDecimal preOrderMinSubtotal,
            String waitlistQueuePrefix, Integer waitlistMaxCalls);

    /** A null waitlistEnabled or platformCouponsEnabled keeps the current value. */
    RestaurantServiceSettings updateForAdministration(
            UUID restaurantId, UUID actorUserId, PreOrderMode preOrderMode, BigDecimal preOrderMinSubtotal,
            Boolean waitlistEnabled, Boolean platformCouponsEnabled);
}
