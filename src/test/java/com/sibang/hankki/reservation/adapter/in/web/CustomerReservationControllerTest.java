package com.sibang.hankki.reservation.adapter.in.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.reservation.application.exception.ReservationNotFoundException;
import com.sibang.hankki.reservation.application.port.in.CustomerReservationUseCase;
import com.sibang.hankki.reservation.application.port.in.ReservationProposalUseCase;
import com.sibang.hankki.reservation.application.port.in.ReservationProposalUseCase.ProposalResult;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.reservation.domain.model.ReservationProposal;
import com.sibang.hankki.reservation.domain.model.ReservationProposalStatus;
import com.sibang.hankki.reservation.domain.model.ReservationStatus;
import com.sibang.hankki.reservation.domain.model.VisitStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CustomerReservationController.class)
@Import(SecurityConfig.class)
class CustomerReservationControllerTest {

    private static final UUID RESERVATION_ID = UUID.fromString("50000000-0000-0000-0000-000000000001");
    private static final String TOKEN = "guest-management-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CustomerReservationUseCase useCase;

    @MockitoBean
    private ReservationProposalUseCase proposalUseCase;
    @MockitoBean
    private com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase preOrderUseCase;

    @BeforeEach
    void configureTimezone() {
        given(useCase.restaurantTimezone(any(UUID.class))).willReturn("Asia/Ho_Chi_Minh");
    }

    @Test
    void readsCurrentStatusWithHeaderToken() throws Exception {
        given(useCase.findById(RESERVATION_ID, TOKEN))
                .willReturn(reservation(ReservationStatus.CONFIRMED, VisitStatus.EXPECTED));

        mockMvc.perform(get("/api/customer/reservations/{id}", RESERVATION_ID)
                        .header(CustomerReservationController.MANAGEMENT_TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.visitStatus").value("EXPECTED"))
                .andExpect(jsonPath("$.restaurantTimezone").value("Asia/Ho_Chi_Minh"));
    }

    @Test
    void invalidOrMissingTokenReturnsNotFound() throws Exception {
        given(useCase.findById(RESERVATION_ID, null)).willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(get("/api/customer/reservations/{id}", RESERVATION_ID))
                .andExpect(status().isNotFound());
    }

    @Test
    void cancellationIsPublicAndCsrfFree() throws Exception {
        given(useCase.cancel(RESERVATION_ID, TOKEN))
                .willReturn(reservation(ReservationStatus.CANCELLED, null));

        mockMvc.perform(post("/api/customer/reservations/{id}/cancel", RESERVATION_ID)
                        .header(CustomerReservationController.MANAGEMENT_TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.visitStatus").doesNotExist());

        verify(useCase).cancel(RESERVATION_ID, TOKEN);
    }

    @Test
    void guestIssuesCheckInTokenWithManagementTokenAndWithoutCsrf() throws Exception {
        given(useCase.issueCheckInToken(RESERVATION_ID, TOKEN)).willReturn("opaque-check-in-token");

        mockMvc.perform(post("/api/customer/reservations/{id}/check-in-token", RESERVATION_ID)
                        .header(CustomerReservationController.MANAGEMENT_TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservationId").value(RESERVATION_ID.toString()))
                .andExpect(jsonPath("$.checkInToken").value("opaque-check-in-token"))
                .andExpect(jsonPath("$.checkInTokenHash").doesNotExist());

        verify(useCase).issueCheckInToken(RESERVATION_ID, TOKEN);
    }

    @Test
    void guestAcceptsProposalWithManagementTokenAndWithoutCsrf() throws Exception {
        Reservation confirmed = reservation(ReservationStatus.CONFIRMED, VisitStatus.EXPECTED);
        ReservationProposal proposal = new ReservationProposal(
                UUID.randomUUID(), RESERVATION_ID, UUID.randomUUID(), confirmed.startsAt(), 2, 1,
                "Later", null, ReservationProposalStatus.ACCEPTED, UUID.randomUUID(),
                Instant.parse("2026-10-01T00:00:00Z"), null, Instant.parse("2026-10-01T01:00:00Z"));
        given(proposalUseCase.acceptForGuest(RESERVATION_ID, proposal.id(), TOKEN))
                .willReturn(new ProposalResult(confirmed, proposal));

        mockMvc.perform(post("/api/customer/reservations/{id}/proposals/{proposalId}/accept",
                        RESERVATION_ID, proposal.id())
                        .header(CustomerReservationController.MANAGEMENT_TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alternativeProposal.status").value("ACCEPTED"));
    }

    @Test
    void guestRequestsAnotherTimeWithManagementTokenAndWithoutCsrf() throws Exception {
        UUID proposalId = UUID.randomUUID();
        Reservation pending = reservation(ReservationStatus.PENDING, null);
        given(proposalUseCase.requestAnotherTimeForGuest(
                RESERVATION_ID, proposalId, TOKEN, "2026-10-20", "18:30"))
                .willReturn(pending);

        mockMvc.perform(post("/api/customer/reservations/{id}/proposals/{proposalId}/request-another-time",
                        RESERVATION_ID, proposalId)
                        .header(CustomerReservationController.MANAGEMENT_TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestedDate":"2026-10-20","requestedTime":"18:30"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(RESERVATION_ID.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.alternativeProposal").doesNotExist());

        verify(proposalUseCase).requestAnotherTimeForGuest(
                RESERVATION_ID, proposalId, TOKEN, "2026-10-20", "18:30");
    }

    @Test
    void guestRequestsChangeWithManagementTokenAndWithoutCsrf() throws Exception {
        Reservation confirmed = reservation(ReservationStatus.CONFIRMED, VisitStatus.EXPECTED);
        ReservationProposal proposal = new ReservationProposal(
                UUID.randomUUID(), RESERVATION_ID, UUID.randomUUID(),
                Instant.parse("2026-10-20T11:30:00Z"), 2, 0, "Window",
                null, ReservationProposalStatus.PENDING,
                com.sibang.hankki.reservation.domain.model.ReservationProposalInitiator.CUSTOMER,
                null, Instant.parse("2026-10-01T00:00:00Z"), null, null);
        given(proposalUseCase.requestChangeForGuest(
                RESERVATION_ID, TOKEN, "2026-10-20", "18:30", "Window"))
                .willReturn(new ProposalResult(confirmed, proposal));

        mockMvc.perform(post("/api/customer/reservations/{id}/change-requests", RESERVATION_ID)
                        .header(CustomerReservationController.MANAGEMENT_TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"requestedDate":"2026-10-20","requestedTime":"18:30","message":"Window"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alternativeProposal.initiator").value("CUSTOMER"));

        verify(proposalUseCase).requestChangeForGuest(
                RESERVATION_ID, TOKEN, "2026-10-20", "18:30", "Window");
    }

    private Reservation reservation(ReservationStatus status, VisitStatus visitStatus) {
        return new Reservation(
                RESERVATION_ID, "SHK-GUEST-1", "guest-key", "a".repeat(64), UUID.randomUUID(), UUID.randomUUID(),
                null, "Minh Lam", null, "0900000000", Instant.parse("2026-10-10T11:30:00Z"),
                Instant.parse("2026-10-10T13:00:00Z"), 2, status, false, visitStatus,
                null, null, "a".repeat(64), null, null, null, 0,
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-01T00:00:00Z"));
    }
}
