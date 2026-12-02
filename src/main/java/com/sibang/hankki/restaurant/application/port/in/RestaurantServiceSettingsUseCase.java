package com.sibang.hankki.restaurant.application.port.in;

import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import java.util.UUID;

public interface RestaurantServiceSettingsUseCase {

    RestaurantServiceSettings get(UUID restaurantId);

    /** Owner scope: only the pre-order minimum subtotal is editable. */
    RestaurantServiceSettings updateMinSubtotal(UUID restaurantId, UUID actorUserId, BigDecimal preOrderMinSubtotal);

    RestaurantServiceSettings updateForAdministration(
            UUID restaurantId, UUID actorUserId, PreOrderMode preOrderMode, BigDecimal preOrderMinSubtotal);
}
