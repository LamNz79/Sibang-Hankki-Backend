package com.sibang.hankki.admin.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.admin.application.port.in.SystemAdminBookingConfigurationUseCase;
import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(SystemAdminBookingConfigurationController.class)
@Import(SecurityConfig.class)
class SystemAdminServiceSettingsControllerTest {

    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID ADMIN_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final String PATH = "/api/admin/restaurants/" + RESTAURANT_ID + "/service-settings";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SystemAdminBookingConfigurationUseCase useCase;

    @MockitoBean
    private OwnerSessionUserDetailsService userDetailsService;

    @BeforeEach
    void keepMockSessionsActive() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
    }

    @Test
    void adminEnablesPreOrderForAnyRestaurant() throws Exception {
        given(useCase.updateServiceSettings(
                RESTAURANT_ID, ADMIN_ID, PreOrderMode.PAY_AT_RESTAURANT, new BigDecimal("150000"), null, null))
                .willReturn(new RestaurantServiceSettings(
                        RESTAURANT_ID, PreOrderMode.PAY_AT_RESTAURANT, new BigDecimal("150000"), false, "A", 3, false));
        given(useCase.getServiceSettings(RESTAURANT_ID)).willReturn(RestaurantServiceSettings.defaults(RESTAURANT_ID));

        mockMvc.perform(get(PATH).with(session("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preOrderMode").value("DISABLED"))
                .andExpect(jsonPath("$.preOrderEnabled").value(false));
        mockMvc.perform(put(PATH).with(session("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preOrderMode\":\"PAY_AT_RESTAURANT\",\"preOrderMinSubtotal\":150000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preOrderEnabled").value(true))
                .andExpect(jsonPath("$.preOrderMinSubtotal").value(150000));
    }

    @Test
    void activationGateFailureReturnsCode() throws Exception {
        given(useCase.updateServiceSettings(RESTAURANT_ID, ADMIN_ID, PreOrderMode.PAY_AT_RESTAURANT, null, null, null))
                .willThrow(new PreOrderException(PreOrderException.Code.PRE_ORDER_NO_AVAILABLE_MENU, "No menu"));

        mockMvc.perform(put(PATH).with(session("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preOrderMode\":\"PAY_AT_RESTAURANT\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRE_ORDER_NO_AVAILABLE_MENU"));
    }

    @Test
    void nonAdminsCannotEnableTheService() throws Exception {
        for (String role : List.of("OWNER", "STAFF", "CUSTOMER")) {
            mockMvc.perform(put(PATH).with(session(role)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"preOrderMode\":\"PAY_AT_RESTAURANT\"}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(useCase);
    }

    private RequestPostProcessor session(String role) {
        SessionUser principal = mock(SessionUser.class);
        given(principal.id()).willReturn(ADMIN_ID);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
