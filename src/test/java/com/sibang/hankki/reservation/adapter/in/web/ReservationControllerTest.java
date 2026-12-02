package com.sibang.hankki.reservation.adapter.in.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.reservation.application.exception.InvalidReservationRequestException;
import com.sibang.hankki.reservation.application.exception.ReservationCapacityUnavailableException;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand;
import com.sibang.hankki.reservation.application.port.in.CreateReservationCommand.PreOrderItem;
import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.reservation.application.port.in.CreateReservationResult;
import com.sibang.hankki.reservation.application.port.in.CreateReservationUseCase;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.reservation.domain.model.ReservationStatus;
import com.sibang.hankki.reservation.domain.model.VisitStatus;
import com.sibang.hankki.user.adapter.out.persistence.entity.UserEntity;
import com.sibang.hankki.user.adapter.out.persistence.repository.UserAuthenticationRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ReservationController.class)
@Import({SecurityConfig.class, OwnerSessionUserDetailsService.class})
class ReservationControllerTest {

    private static final UUID CUSTOMER_ID = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final String PASSWORD = "test-password";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private CreateReservationUseCase createReservationUseCase;

    @MockitoBean
    private UserAuthenticationRepository userRepository;

    @BeforeEach
    void configureUsers() {
        configureUser("customer", "CUSTOMER", CUSTOMER_ID);
        configureUser("owner", "OWNER", UUID.randomUUID());
    }

    @Test
    void createsReservationWithThePublicResponseContract() throws Exception {
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.isNull()))
                .willReturn(result(false));

        mockMvc.perform(post("/api/reservations")
                        .header("Idempotency-Key", "request-1")
                        .contentType("application/json")
                        .content(requestJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reference").value("SHK-ABC123"))
                .andExpect(jsonPath("$.restaurantSlug").value("anan-saigon"))
                .andExpect(jsonPath("$.date").value("2026-10-05"))
                .andExpect(jsonPath("$.time").value("18:30"))
                .andExpect(jsonPath("$.partySize").value(2))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.restaurantTimezone").value("Asia/Ho_Chi_Minh"))
                .andExpect(jsonPath("$.requiresRestaurantConfirmation").value(false))
                .andExpect(jsonPath("$.managementToken").value("raw-management-token"));
    }

    @Test
    void passesPreOrderItemsThroughAndExposesPreOrderErrorsWithCodes() throws Exception {
        UUID menuId = UUID.fromString("10000000-0000-0000-0000-000000000001");
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.argThat(command -> command != null
                        && command.preOrderItems().equals(List.of(new PreOrderItem(menuId, 2)))),
                org.mockito.ArgumentMatchers.isNull()))
                .willThrow(new PreOrderException(PreOrderException.Code.PRE_ORDER_DISABLED, "disabled"));

        mockMvc.perform(post("/api/reservations")
                        .header("Idempotency-Key", "request-pre-order")
                        .contentType("application/json")
                        .content(requestJson().replace("\"0900000000\"",
                                "\"0900000000\",\"preOrderItems\":[{\"menuId\":\"" + menuId + "\",\"quantity\":2}]")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRE_ORDER_DISABLED"));
    }

    @Test
    void legacyRequestWithoutItemsSendsEmptyListAndReturnsNullPreOrder() throws Exception {
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.argThat(command -> command != null && command.preOrderItems().isEmpty()),
                org.mockito.ArgumentMatchers.isNull()))
                .willReturn(result(false));

        mockMvc.perform(post("/api/reservations")
                        .header("Idempotency-Key", "request-legacy")
                        .contentType("application/json")
                        .content(requestJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.preOrder").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void idempotencyReplayReturnsOk() throws Exception {
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.isNull()))
                .willReturn(result(true));

        mockMvc.perform(post("/api/reservations")
                        .header("Idempotency-Key", "request-1")
                        .contentType("application/json")
                        .content(requestJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managementToken").doesNotExist());
    }

    @Test
    void authenticatedCustomerIsLinkedButOwnerIsNot() throws Exception {
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.eq(CUSTOMER_ID)))
                .willReturn(result(false));
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.isNull()))
                .willReturn(result(false));

        mockMvc.perform(post("/api/reservations")
                        .session(login("customer"))
                        .header("Idempotency-Key", "customer-request")
                        .contentType("application/json")
                        .content(requestJson()))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/reservations")
                        .session(login("owner"))
                        .header("Idempotency-Key", "owner-request")
                        .contentType("application/json")
                        .content(requestJson()))
                .andExpect(status().isCreated());

        verify(createReservationUseCase).create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.eq(CUSTOMER_ID));
        verify(createReservationUseCase).create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.isNull());
    }

    @Test
    void mapsValidationAndCapacityErrors() throws Exception {
        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.isNull()))
                .willThrow(new InvalidReservationRequestException("invalid"));
        mockMvc.perform(post("/api/reservations").contentType("application/json").content(requestJson()))
                .andExpect(status().isBadRequest());

        given(createReservationUseCase.create(
                org.mockito.ArgumentMatchers.any(CreateReservationCommand.class),
                org.mockito.ArgumentMatchers.isNull()))
                .willThrow(new ReservationCapacityUnavailableException());
        mockMvc.perform(post("/api/reservations")
                        .header("Idempotency-Key", "request-1")
                        .contentType("application/json")
                        .content(requestJson()))
                .andExpect(status().isConflict());
    }

    private CreateReservationResult result(boolean replay) {
        Reservation reservation = new Reservation(
                UUID.randomUUID(), "SHK-ABC123", "request-1", "a".repeat(64), UUID.randomUUID(), UUID.randomUUID(),
                null, "Minh Lam", null, "0900000000", Instant.parse("2026-10-05T11:30:00Z"),
                Instant.parse("2026-10-05T13:00:00Z"), 2, ReservationStatus.CONFIRMED, false, VisitStatus.EXPECTED,
                null, null, null, null, null, null, 0,
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-01T00:00:00Z"));
        return new CreateReservationResult(
                reservation, "anan-saigon", "Asia/Ho_Chi_Minh",
                LocalDate.of(2026, 10, 5), LocalTime.of(18, 30),
                false, replay, replay ? null : "raw-management-token", null);
    }

    private String requestJson() {
        return """
                {"restaurantSlug":"anan-saigon","date":"2026-10-05","time":"18:30","partySize":2,
                 "customerName":"Minh Lam","customerPhone":"0900000000"}
                """;
    }

    private void configureUser(String userid, String role, UUID id) {
        UserEntity user = org.mockito.Mockito.mock(UserEntity.class);
        given(user.getId()).willReturn(id);
        given(user.getUserid()).willReturn(userid);
        given(user.getPasswordHash()).willReturn(passwordEncoder.encode(PASSWORD));
        given(user.getRole()).willReturn(role);
        given(userRepository.findByUseridAndStatusAndDeletedAtIsNull(userid, "ACTIVE"))
                .willReturn(Optional.of(user));
    }

    private MockHttpSession login(String userid) throws Exception {
        return (MockHttpSession) mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("userid", userid)
                        .param("password", PASSWORD))
                .andExpect(status().isNoContent())
                .andReturn().getRequest().getSession(false);
    }
}
