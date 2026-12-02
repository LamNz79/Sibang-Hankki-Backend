package com.sibang.hankki.restaurant.application;

import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.restaurant.application.exception.PreOrderException.Code;
import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.application.port.in.RestaurantServiceSettingsUseCase;
import com.sibang.hankki.restaurant.application.port.out.RestaurantServiceSettingsPort;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RestaurantServiceSettingsService implements RestaurantServiceSettingsUseCase {

    private static final BigDecimal MAX_MIN_SUBTOTAL = new BigDecimal("9999999999999999.99");

    private final RestaurantServiceSettingsPort port;

    public RestaurantServiceSettingsService(RestaurantServiceSettingsPort port) {
        this.port = port;
    }

    @Override
    @Transactional(readOnly = true)
    public RestaurantServiceSettings get(UUID restaurantId) {
        return port.findByRestaurantId(restaurantId).orElseGet(() -> RestaurantServiceSettings.defaults(restaurantId));
    }

    @Override
    @Transactional
    public RestaurantServiceSettings updateMinSubtotal(
            UUID restaurantId, UUID actorUserId, BigDecimal preOrderMinSubtotal) {
        RestaurantServiceSettings current = get(restaurantId);
        return port.save(new RestaurantServiceSettings(
                restaurantId, current.preOrderMode(), validMinSubtotal(preOrderMinSubtotal)), actorUserId);
    }

    @Override
    @Transactional
    public RestaurantServiceSettings updateForAdministration(
            UUID restaurantId, UUID actorUserId, PreOrderMode preOrderMode, BigDecimal preOrderMinSubtotal) {
        if (preOrderMode == null) {
            throw new PreOrderException(Code.SERVICE_SETTINGS_INVALID, "preOrderMode is required");
        }
        BigDecimal minSubtotal = validMinSubtotal(preOrderMinSubtotal);
        if (preOrderMode != PreOrderMode.DISABLED && !port.hasAvailableMenu(restaurantId)) {
            throw new PreOrderException(Code.PRE_ORDER_NO_AVAILABLE_MENU,
                    "Pre-order needs at least one available menu item");
        }
        return port.save(new RestaurantServiceSettings(restaurantId, preOrderMode, minSubtotal), actorUserId);
    }

    private BigDecimal validMinSubtotal(BigDecimal value) {
        if (value != null && (value.signum() < 0 || value.compareTo(MAX_MIN_SUBTOTAL) > 0 || value.scale() > 2)) {
            throw new PreOrderException(Code.SERVICE_SETTINGS_INVALID,
                    "preOrderMinSubtotal must be a non-negative amount with at most 2 decimals");
        }
        return value;
    }
}
