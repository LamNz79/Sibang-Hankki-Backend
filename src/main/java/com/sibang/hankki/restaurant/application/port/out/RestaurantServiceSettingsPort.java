package com.sibang.hankki.restaurant.application.port.out;

import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import java.util.Optional;
import java.util.UUID;

public interface RestaurantServiceSettingsPort {

    Optional<RestaurantServiceSettings> findByRestaurantId(UUID restaurantId);

    RestaurantServiceSettings save(RestaurantServiceSettings settings, UUID actorUserId);

    boolean hasAvailableMenu(UUID restaurantId);

    /** Waitlist activation gate: the restaurant is approved (ACTIVE) and has business hours. */
    boolean isActiveWithBusinessHours(UUID restaurantId);
}
