package com.sibang.hankki.restaurant.adapter.in.web;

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

import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.application.port.in.RestaurantServiceSettingsUseCase;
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

@WebMvcTest(OwnerServiceSettingsController.class)
@Import(SecurityConfig.class)
class OwnerServiceSettingsControllerTest {

    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID OWNER_ID = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final String PATH = "/api/owner/settings/services";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RestaurantServiceSettingsUseCase useCase;

    @MockitoBean
    private OwnerSessionUserDetailsService userDetailsService;

    @BeforeEach
    void keepMockSessionsActive() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
    }

    @Test
    void ownerReadsOwnRestaurantAndOnlyChangesMinSubtotal() throws Exception {
        given(useCase.get(RESTAURANT_ID)).willReturn(new RestaurantServiceSettings(
                RESTAURANT_ID, PreOrderMode.PAY_AT_RESTAURANT, null, false, "A", 3, false));
        given(useCase.updateForOwner(RESTAURANT_ID, OWNER_ID, new BigDecimal("50000"), null, null))
                .willReturn(new RestaurantServiceSettings(
                        RESTAURANT_ID, PreOrderMode.DISABLED, new BigDecimal("50000"), false, "A", 3, false));

        mockMvc.perform(get(PATH).with(session("OWNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preOrderEnabled").value(true));
        // preOrderMode in the body is ignored: owners cannot enable the service.
        mockMvc.perform(put(PATH).with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preOrderMode\":\"PAY_AT_RESTAURANT\",\"preOrderMinSubtotal\":50000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preOrderMode").value("DISABLED"))
                .andExpect(jsonPath("$.preOrderMinSubtotal").value(50000));

        verify(useCase).updateForOwner(RESTAURANT_ID, OWNER_ID, new BigDecimal("50000"), null, null);
    }

    @Test
    void staffAndCustomersCannotEditServiceSettings() throws Exception {
        for (String role : List.of("STAFF", "CUSTOMER")) {
            mockMvc.perform(put(PATH).with(session(role)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"preOrderMinSubtotal\":0}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(useCase);
    }

    private RequestPostProcessor session(String role) {
        SessionUser principal = mock(SessionUser.class);
        given(principal.id()).willReturn(OWNER_ID);
        given(principal.restaurantId()).willReturn(RESTAURANT_ID);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
