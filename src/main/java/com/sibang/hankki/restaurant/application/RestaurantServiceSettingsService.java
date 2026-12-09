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
    public RestaurantServiceSettings updateForOwner(
            UUID restaurantId, UUID actorUserId, BigDecimal preOrderMinSubtotal,
            String waitlistQueuePrefix, Integer waitlistMaxCalls) {
        RestaurantServiceSettings current = get(restaurantId);
        String prefix = waitlistQueuePrefix == null ? current.waitlistQueuePrefix() : waitlistQueuePrefix;
        int maxCalls = waitlistMaxCalls == null ? current.waitlistMaxCalls() : waitlistMaxCalls;
        if (!prefix.matches("[A-Z]{1,4}")) {
            throw new PreOrderException(Code.SERVICE_SETTINGS_INVALID,
                    "waitlistQueuePrefix must be 1 to 4 uppercase letters");
        }
        if (maxCalls < 1 || maxCalls > 10) {
            throw new PreOrderException(Code.SERVICE_SETTINGS_INVALID, "waitlistMaxCalls must be between 1 and 10");
        }
        return port.save(new RestaurantServiceSettings(
                restaurantId, current.preOrderMode(), validMinSubtotal(preOrderMinSubtotal),
                current.waitlistEnabled(), prefix, maxCalls, current.platformCouponsEnabled()), actorUserId);
    }

    @Override
    @Transactional
    public RestaurantServiceSettings updateForAdministration(
            UUID restaurantId, UUID actorUserId, PreOrderMode preOrderMode, BigDecimal preOrderMinSubtotal,
            Boolean waitlistEnabled, Boolean platformCouponsEnabled) {
        if (preOrderMode == null) {
            throw new PreOrderException(Code.SERVICE_SETTINGS_INVALID, "preOrderMode is required");
        }
        BigDecimal minSubtotal = validMinSubtotal(preOrderMinSubtotal);
        if (preOrderMode != PreOrderMode.DISABLED && !port.hasAvailableMenu(restaurantId)) {
            throw new PreOrderException(Code.PRE_ORDER_NO_AVAILABLE_MENU,
                    "Pre-order needs at least one available menu item");
        }
        RestaurantServiceSettings current = get(restaurantId);
        boolean waitlist = waitlistEnabled == null ? current.waitlistEnabled() : waitlistEnabled;
        if (waitlist && !current.waitlistEnabled() && !port.isActiveWithBusinessHours(restaurantId)) {
            throw new PreOrderException(Code.WAITLIST_ACTIVATION_GATE,
                    "Waitlist needs an approved (ACTIVE) restaurant with business hours");
        }
        return port.save(new RestaurantServiceSettings(restaurantId, preOrderMode, minSubtotal, waitlist,
                current.waitlistQueuePrefix(), current.waitlistMaxCalls(),
                platformCouponsEnabled == null ? current.platformCouponsEnabled() : platformCouponsEnabled), actorUserId);
    }

    private BigDecimal validMinSubtotal(BigDecimal value) {
        if (value != null && (value.signum() < 0 || value.compareTo(MAX_MIN_SUBTOTAL) > 0 || value.scale() > 2)) {
            throw new PreOrderException(Code.SERVICE_SETTINGS_INVALID,
                    "preOrderMinSubtotal must be a non-negative amount with at most 2 decimals");
        }
        return value;
    }
}
