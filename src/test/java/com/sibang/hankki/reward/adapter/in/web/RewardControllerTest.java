package com.sibang.hankki.reward.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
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
import com.sibang.hankki.reward.application.exception.RewardException;
import com.sibang.hankki.reward.application.port.in.RewardUseCase;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.RewardsSummary;
import java.time.LocalDate;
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

@WebMvcTest(RewardController.class)
@Import(SecurityConfig.class)
class RewardControllerTest {

    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID USER_ID = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final String PROGRAM_BODY = """
            {"goalVisits":5,"active":true,"reward":{"title":"Free dessert","discountType":"AMOUNT",
             "discountValue":50000}}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RewardUseCase useCase;

    @MockitoBean
    private OwnerSessionUserDetailsService userDetailsService;

    @BeforeEach
    void keepMockSessionsActive() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
    }

    @Test
    void onlyOwnersEditTheProgramAndStaffSeeIt() throws Exception {
        mockMvc.perform(put("/api/owner/reward-program").with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(PROGRAM_BODY))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
        mockMvc.perform(get("/api/owner/reward-program").with(session("STAFF"))).andExpect(status().isNoContent());
        mockMvc.perform(put("/api/owner/reward-program").with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(PROGRAM_BODY))
                .andExpect(status().isOk());
    }

    @Test
    void customersReadRewardsAndALockedBirthDateUsesTheCodeBody() throws Exception {
        given(useCase.summary(USER_ID)).willReturn(new RewardsSummary(null, List.of(), null, List.of()));
        mockMvc.perform(get("/api/customer/rewards").with(session("CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stampCards").isArray());
        mockMvc.perform(get("/api/customer/rewards").with(session("OWNER"))).andExpect(status().isForbidden());

        willThrow(new RewardException(RewardException.Code.REWARD_BIRTH_DATE_LOCKED, "locked"))
                .given(useCase).setBirthDate(eq(USER_ID), eq(LocalDate.of(1990, 1, 2)));
        mockMvc.perform(put("/api/customer/rewards/birth-date").with(session("CUSTOMER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"birthDate\":\"1990-01-02\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REWARD_BIRTH_DATE_LOCKED"));
    }

    @Test
    void theBirthdayCouponIsAdminOnly() throws Exception {
        mockMvc.perform(get("/api/admin/rewards/birthday").with(session("OWNER"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/rewards/birthday").with(session("ADMIN"))).andExpect(status().isNoContent());
    }

    @Test
    void onlyAdminsCorrectACustomersBirthDate() throws Exception {
        UUID customerId = UUID.randomUUID();
        String body = "{\"birthDate\":\"1990-01-02\"}";
        for (String role : List.of("CUSTOMER", "OWNER", "STAFF")) {
            mockMvc.perform(put("/api/admin/customers/{id}/birth-date", customerId).with(session(role)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(useCase);
        mockMvc.perform(put("/api/admin/customers/{id}/birth-date", customerId).with(session("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent());
        verify(useCase).adminSetBirthDate(customerId, LocalDate.of(1990, 1, 2));
    }

    private RequestPostProcessor session(String role) {
        SessionUser principal = mock(SessionUser.class);
        given(principal.id()).willReturn(USER_ID);
        given(principal.restaurantId()).willReturn(RESTAURANT_ID);
        given(principal.role()).willReturn(role);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
