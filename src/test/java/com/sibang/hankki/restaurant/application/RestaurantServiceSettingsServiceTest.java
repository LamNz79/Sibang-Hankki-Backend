package com.sibang.hankki.restaurant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.application.port.out.RestaurantServiceSettingsPort;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RestaurantServiceSettingsServiceTest {

    private static final UUID RESTAURANT_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();

    private final RestaurantServiceSettingsPort port = mock(RestaurantServiceSettingsPort.class);
    private final RestaurantServiceSettingsService service = new RestaurantServiceSettingsService(port);

    @Test
    void defaultsToDisabledWhenNoRowExists() {
        when(port.findByRestaurantId(RESTAURANT_ID)).thenReturn(Optional.empty());

        RestaurantServiceSettings settings = service.get(RESTAURANT_ID);

        assertThat(settings.preOrderMode()).isEqualTo(PreOrderMode.DISABLED);
        assertThat(settings.preOrderEnabled()).isFalse();
    }

    @Test
    void activationIsRejectedWithoutAnAvailableMenu() {
        when(port.hasAvailableMenu(RESTAURANT_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.updateForAdministration(
                RESTAURANT_ID, ACTOR_ID, PreOrderMode.PAY_AT_RESTAURANT, null, null, null))
                .isInstanceOfSatisfying(PreOrderException.class, error ->
                        assertThat(error.code()).isEqualTo(PreOrderException.Code.PRE_ORDER_NO_AVAILABLE_MENU));
        verify(port, never()).save(any(), any());
    }

    @Test
    void adminEnablesWhenMenuIsAvailableAndCanAlwaysDisable() {
        when(port.hasAvailableMenu(RESTAURANT_ID)).thenReturn(true);
        when(port.save(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.updateForAdministration(
                RESTAURANT_ID, ACTOR_ID, PreOrderMode.PAY_AT_RESTAURANT, new BigDecimal("150000"), null, null).preOrderEnabled())
                .isTrue();
        assertThat(service.updateForAdministration(RESTAURANT_ID, ACTOR_ID, PreOrderMode.DISABLED, null, null, null)
                .preOrderEnabled()).isFalse();
    }

    @Test
    void ownerUpdateKeepsTheAdminChosenMode() {
        when(port.findByRestaurantId(RESTAURANT_ID)).thenReturn(Optional.of(
                RestaurantServiceSettings.defaults(RESTAURANT_ID)));
        when(port.save(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

        RestaurantServiceSettings updated = service.updateForOwner(RESTAURANT_ID, ACTOR_ID, new BigDecimal("50000"), null, null);

        assertThat(updated.preOrderMode()).isEqualTo(PreOrderMode.DISABLED);
        assertThat(updated.preOrderMinSubtotal()).isEqualByComparingTo("50000");
    }

    @Test
    void rejectsNegativeOrOverPreciseMinimumAndMissingMode() {
        assertThatThrownBy(() -> service.updateForOwner(RESTAURANT_ID, ACTOR_ID, new BigDecimal("-1"), null, null))
                .isInstanceOf(PreOrderException.class);
        assertThatThrownBy(() -> service.updateForOwner(RESTAURANT_ID, ACTOR_ID, new BigDecimal("1.001"), null, null))
                .isInstanceOf(PreOrderException.class);
        assertThatThrownBy(() -> service.updateForAdministration(RESTAURANT_ID, ACTOR_ID, null, null, null, null))
                .isInstanceOf(PreOrderException.class);
        verify(port, never()).save(any(), any());
    }
}
