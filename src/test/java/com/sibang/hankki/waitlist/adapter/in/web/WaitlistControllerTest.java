package com.sibang.hankki.waitlist.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.waitlist.application.exception.WaitlistException;
import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.port.in.MemberTokenUseCase;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase;
import com.sibang.hankki.waitlist.domain.model.WaitlistRegistrationMethod;
import com.sibang.hankki.waitlist.domain.model.WaitlistStatus;
import java.time.Instant;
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

@WebMvcTest({VenueWaitlistController.class, CustomerWaitlistController.class, OwnerWaitlistController.class})
@Import(SecurityConfig.class)
class WaitlistControllerTest {

    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID USER_ID = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID ENTRY_ID = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final String VENUE = "/api/venue/restaurants/anan/waitlist";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WaitlistUseCase useCase;

    @MockitoBean
    private MemberTokenUseCase memberTokens;

    @MockitoBean
    private OwnerSessionUserDetailsService userDetailsService;

    @BeforeEach
    void keepMockSessionsActive() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
    }

    @Test
    void registrationReturnsCreatedThenOkOnReplay() throws Exception {
        given(useCase.register(eq("anan"), eq(USER_ID), eq(RESTAURANT_ID), any()))
                .willReturn(new WaitlistUseCase.RegistrationResult(entry(), false))
                .willReturn(new WaitlistUseCase.RegistrationResult(entry(), true));
        String body = "{\"idempotencyKey\":\"k\",\"partySize\":2,\"method\":\"PHONE\",\"phone\":\"0901111111\","
                + "\"customerName\":\"Lan\"}";

        mockMvc.perform(post(VENUE + "/entries").with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.queueNumber").value("A-018"))
                .andExpect(jsonPath("$.restaurant.slug").value("anan"))
                .andExpect(jsonPath("$.partiesAhead").value(3))
                .andExpect(jsonPath("$.customerPhone").doesNotExist());
        mockMvc.perform(post(VENUE + "/entries").with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(useCase, org.mockito.Mockito.times(2)).register(eq("anan"), eq(USER_ID),
                eq(RESTAURANT_ID), argThat(command -> "Lan".equals(command.customerName())));
    }

    @Test
    void seatReturnsTheLinkedReservation() throws Exception {
        UUID reservationId = UUID.fromString("90000000-0000-0000-0000-000000000001");
        given(useCase.seat(ENTRY_ID, RESTAURANT_ID, USER_ID)).willReturn(entry(reservationId));

        mockMvc.perform(post("/api/owner/waitlist/entries/" + ENTRY_ID + "/seat").with(session("STAFF")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservationId").value(reservationId.toString()));
    }

    @Test
    void errorsUseTheCodeBody() throws Exception {
        given(useCase.venueSummary("anan", RESTAURANT_ID))
                .willThrow(new WaitlistException(WaitlistException.Code.WAITLIST_FORBIDDEN, "Not your restaurant"));
        given(useCase.call(ENTRY_ID, RESTAURANT_ID, USER_ID)).willThrow(new WaitlistException(
                WaitlistException.Code.WAITLIST_MAX_CALLS_REACHED, "Already called 3 times"));

        mockMvc.perform(get(VENUE).with(session("STAFF")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WAITLIST_FORBIDDEN"));
        mockMvc.perform(post("/api/owner/waitlist/entries/" + ENTRY_ID + "/call").with(session("STAFF")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WAITLIST_MAX_CALLS_REACHED"))
                .andExpect(jsonPath("$.message").value("Already called 3 times"));
    }

    @Test
    void staffQueueShowsStaffFields() throws Exception {
        given(useCase.staffQueue(RESTAURANT_ID, LocalDate.of(2026, 12, 8))).willReturn(
                new WaitlistUseCase.StaffQueue(LocalDate.of(2026, 12, 8), true, 3, List.of(entry())));

        mockMvc.perform(get("/api/owner/waitlist?date=2026-12-08").with(session("STAFF")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxCalls").value(3))
                .andExpect(jsonPath("$.entries[0].customerPhone").value("0901111111"))
                .andExpect(jsonPath("$.entries[0].callCount").value(1))
                .andExpect(jsonPath("$.entries[0].reservationId").isEmpty());
    }

    @Test
    void rolesAreEnforced() throws Exception {
        mockMvc.perform(get(VENUE).with(session("CUSTOMER"))).andExpect(status().isForbidden());
        mockMvc.perform(get(VENUE).with(session("ADMIN"))).andExpect(status().isForbidden());
        mockMvc.perform(get(VENUE)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/customer/member-token").with(session("STAFF")).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/customer/waitlist/entries/" + ENTRY_ID).with(session("OWNER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/owner/waitlist").with(session("CUSTOMER"))).andExpect(status().isForbidden());
        verifyNoInteractions(useCase, memberTokens);
    }

    @Test
    void customerGetsMemberTokenAndOwnEntry() throws Exception {
        given(memberTokens.issue(USER_ID)).willReturn(
                new MemberTokenUseCase.IssuedMemberToken("tok", Instant.parse("2026-12-08T03:02:00Z")));
        given(useCase.customerEntry(ENTRY_ID, USER_ID)).willReturn(entry());

        mockMvc.perform(post("/api/customer/member-token").with(session("CUSTOMER")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("tok"))
                .andExpect(jsonPath("$.expiresAt").value("2026-12-08T03:02:00Z"));
        mockMvc.perform(get("/api/customer/waitlist/entries/" + ENTRY_ID).with(session("CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CALLED"));
    }

    private static WaitlistEntry entry() {
        return entry(null);
    }

    private static WaitlistEntry entry(UUID reservationId) {
        return new WaitlistEntry(ENTRY_ID, RESTAURANT_ID, "anan", "Anan", LocalDate.of(2026, 12, 8), 18, "A-018", 2,
                WaitlistRegistrationMethod.PHONE, null, null, "0901111111", WaitlistStatus.CALLED, 1,
                Instant.parse("2026-12-08T03:10:00Z"), null, null, null, "fp", 1,
                Instant.parse("2026-12-08T03:00:00Z"), 3, reservationId);
    }

    private RequestPostProcessor session(String role) {
        SessionUser principal = mock(SessionUser.class);
        given(principal.id()).willReturn(USER_ID);
        given(principal.restaurantId()).willReturn(RESTAURANT_ID);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
