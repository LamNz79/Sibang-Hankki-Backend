package com.sibang.hankki.reservation.adapter.in.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.reservation.application.exception.InvalidReservationRequestException;
import com.sibang.hankki.reservation.application.exception.ReservationNotFoundException;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase.OwnerWalkInCommand;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationCommandUseCase.OwnerWalkInResult;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationReadUseCase;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationReadUseCase.OwnerReservationPage;
import com.sibang.hankki.reservation.application.port.in.OwnerReservationReadUseCase.OwnerReservationSummary;
import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase.PreOrderView;
import com.sibang.hankki.reservation.application.port.in.ReservationProposalUseCase;
import com.sibang.hankki.reservation.application.port.in.ReservationProposalUseCase.ProposalResult;
import com.sibang.hankki.reservation.domain.model.Reservation;
import com.sibang.hankki.reservation.domain.model.ReservationProposal;
import com.sibang.hankki.reservation.domain.model.ReservationProposalStatus;
import com.sibang.hankki.reservation.domain.model.ReservationStatus;
import com.sibang.hankki.reservation.domain.model.VisitStatus;
import com.sibang.hankki.restaurant.application.exception.PreOrderException;
import com.sibang.hankki.user.adapter.out.persistence.entity.UserEntity;
import com.sibang.hankki.user.adapter.out.persistence.repository.UserAuthenticationRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest({OwnerReservationController.class, OwnerCheckInController.class})
@Import({SecurityConfig.class, OwnerSessionUserDetailsService.class})
class OwnerReservationControllerTest {

    private static final String PASSWORD = "test-password";
    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID RESERVATION_ID = UUID.fromString("50000000-0000-0000-0000-000000000001");
    private static final UUID OWNER_ID = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID STAFF_ID = UUID.fromString("60000000-0000-0000-0000-000000000002");
    private static final String CHECK_IN_TOKEN = "opaque-check-in-token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private OwnerReservationReadUseCase readUseCase;

    @MockitoBean
    private OwnerReservationCommandUseCase commandUseCase;

    @MockitoBean
    private ReservationProposalUseCase proposalUseCase;
    @MockitoBean
    private com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase preOrderUseCase;

    @MockitoBean
    private com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase couponUseCase;

    @MockitoBean
    private UserAuthenticationRepository userRepository;

    @BeforeEach
    void configureUsers() {
        UserEntity owner = user(OWNER_ID, "owner", "OWNER", RESTAURANT_ID);
        UserEntity staff = user(STAFF_ID, "staff", "STAFF", RESTAURANT_ID);
        UserEntity customer = user(UUID.randomUUID(), "customer", "CUSTOMER", null);
        given(userRepository.findByUseridAndStatusAndDeletedAtIsNull("owner", "ACTIVE"))
                .willReturn(Optional.of(owner));
        given(userRepository.findByUseridAndStatusAndDeletedAtIsNull("staff", "ACTIVE"))
                .willReturn(Optional.of(staff));
        given(userRepository.findByUseridAndStatusAndDeletedAtIsNull("customer", "ACTIVE"))
                .willReturn(Optional.of(customer));
        given(readUseCase.restaurantTimezone(RESTAURANT_ID)).willReturn("Asia/Ho_Chi_Minh");
    }

    @Test
    void unauthenticatedListReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/owner/reservations"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerListUsesSessionRestaurantAndHidesInternalFields() throws Exception {
        given(readUseCase.findAll(RESTAURANT_ID)).willReturn(List.of(reservation()));
        given(readUseCase.findCustomerCancellations(org.mockito.ArgumentMatchers.anyList()))
                .willReturn(java.util.Map.of(RESERVATION_ID, Instant.parse("2026-10-01T03:00:00Z")));

        mockMvc.perform(get("/api/owner/reservations").session(login("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(RESERVATION_ID.toString()))
                .andExpect(jsonPath("$[0].reference").value("SHK-OWNER-1"))
                .andExpect(jsonPath("$[0].customerName").value("Minh Lam"))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].visitStatus").value("EXPECTED"))
                .andExpect(jsonPath("$[0].restaurantTimezone").value("Asia/Ho_Chi_Minh"))
                .andExpect(jsonPath("$[0].cancelledByCustomerAt").value("2026-10-01T03:00:00Z"))
                .andExpect(jsonPath("$[0].idempotencyKey").doesNotExist())
                .andExpect(jsonPath("$[0].requestFingerprint").doesNotExist())
                .andExpect(jsonPath("$[0].checkInTokenHash").doesNotExist())
                .andExpect(jsonPath("$[0].version").doesNotExist());

        verify(readUseCase).findAll(RESTAURANT_ID);
    }

    @Test
    void ownerPagedListUsesDefaultsAndReturnsContract() throws Exception {
        given(readUseCase.findPage(RESTAURANT_ID, 0, 20, null, null, null, null))
                .willReturn(new OwnerReservationPage(
                        List.of(reservation()), 0, 20, 123, 7,
                        new OwnerReservationSummary(13, 3, 2, 0)));

        mockMvc.perform(get("/api/owner/reservations/paged").session(login("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(RESERVATION_ID.toString()))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(123))
                .andExpect(jsonPath("$.totalPages").value(7))
                .andExpect(jsonPath("$.summary.confirmed").value(13))
                .andExpect(jsonPath("$.summary.checkedIn").value(3))
                .andExpect(jsonPath("$.summary.cancelled").value(2))
                .andExpect(jsonPath("$.summary.noShow").value(0));
    }

    @Test
    void staffCanUsePagedFiltersAndSessionRestaurantScope() throws Exception {
        given(readUseCase.findPage(
                RESTAURANT_ID, 2, 10, " Minh ", "CONFIRMED", "2026-10-01", "2026-10-31"))
                .willReturn(new OwnerReservationPage(
                        List.of(), 2, 10, 0, 0, new OwnerReservationSummary(0, 0, 0, 0)));

        mockMvc.perform(get("/api/owner/reservations/paged")
                        .session(login("staff"))
                        .param("page", "2")
                        .param("size", "10")
                        .param("query", " Minh ")
                        .param("status", "CONFIRMED")
                        .param("dateFrom", "2026-10-01")
                        .param("dateTo", "2026-10-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        verify(readUseCase).findPage(
                RESTAURANT_ID, 2, 10, " Minh ", "CONFIRMED", "2026-10-01", "2026-10-31");
    }

    @Test
    void pagedListBlocksAnonymousAndCustomer() throws Exception {
        mockMvc.perform(get("/api/owner/reservations/paged"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/owner/reservations/paged").session(login("customer")))
                .andExpect(status().isForbidden());
    }

    @Test
    void pagedListRejectsInvalidParameters() throws Exception {
        given(readUseCase.findPage(RESTAURANT_ID, -1, 20, null, null, null, null))
                .willThrow(new InvalidReservationRequestException("invalid page"));
        given(readUseCase.findPage(RESTAURANT_ID, 0, 101, null, null, null, null))
                .willThrow(new InvalidReservationRequestException("invalid size"));
        given(readUseCase.findPage(RESTAURANT_ID, 0, 20, null, "ACTIVE", null, null))
                .willThrow(new InvalidReservationRequestException("invalid status"));
        given(readUseCase.findPage(RESTAURANT_ID, 0, 20, null, null, "not-a-date", null))
                .willThrow(new InvalidReservationRequestException("invalid date"));
        MockHttpSession owner = login("owner");

        mockMvc.perform(get("/api/owner/reservations/paged").session(owner).param("page", "-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/owner/reservations/paged").session(owner).param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/owner/reservations/paged").session(owner).param("status", "ACTIVE"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/owner/reservations/paged").session(owner).param("dateFrom", "not-a-date"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/owner/reservations/paged").session(owner).param("page", "NaN"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void staffCanReadOwnedDetail() throws Exception {
        given(readUseCase.findById(RESERVATION_ID, RESTAURANT_ID)).willReturn(reservation());

        mockMvc.perform(get("/api/owner/reservations/{id}", RESERVATION_ID).session(login("staff")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(RESERVATION_ID.toString()));

        verify(readUseCase).findById(RESERVATION_ID, RESTAURANT_ID);
    }

    @Test
    void detailFromAnotherRestaurantReturnsNotFound() throws Exception {
        given(readUseCase.findById(RESERVATION_ID, RESTAURANT_ID))
                .willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(get("/api/owner/reservations/{id}", RESERVATION_ID).session(login("owner")))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerCanConfirmUsingSessionRestaurantAndActor() throws Exception {
        given(commandUseCase.confirm(RESERVATION_ID, RESTAURANT_ID, OWNER_ID)).willReturn(reservation());

        mockMvc.perform(post("/api/owner/reservations/{id}/confirm", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.visitStatus").value("EXPECTED"));

        verify(commandUseCase).confirm(RESERVATION_ID, RESTAURANT_ID, OWNER_ID);
    }

    @Test
    void ownerAndStaffCanCreateWalkInUsingOnlySessionScope() throws Exception {
        Reservation arrived = reservation(ReservationStatus.CONFIRMED, VisitStatus.ARRIVED);
        OwnerWalkInCommand ownerCommand = new OwnerWalkInCommand(
                "owner-walk-in", RESTAURANT_ID, OWNER_ID, "Nguyen Van A", "0901234567", 4, "Window");
        OwnerWalkInCommand staffCommand = new OwnerWalkInCommand(
                "staff-walk-in", RESTAURANT_ID, STAFF_ID, "Nguyen Van A", "0901234567", 4, "Window");
        given(commandUseCase.createWalkIn(ownerCommand)).willReturn(new OwnerWalkInResult(arrived, false));
        given(commandUseCase.createWalkIn(staffCommand)).willReturn(new OwnerWalkInResult(arrived, false));

        for (String userid : new String[] {"owner", "staff"}) {
            mockMvc.perform(post("/api/owner/reservations/walk-ins")
                            .with(csrf())
                            .session(login(userid))
                            .header("Idempotency-Key", userid + "-walk-in")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "customerName": "Nguyen Van A",
                                      "customerPhone": "0901234567",
                                      "partySize": 4,
                                      "specialRequest": "Window"
                                    }
                                    """))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("CONFIRMED"))
                    .andExpect(jsonPath("$.visitStatus").value("ARRIVED"));
        }

        verify(commandUseCase).createWalkIn(ownerCommand);
        verify(commandUseCase).createWalkIn(staffCommand);
    }

    @Test
    void walkInReplayReturnsOkAndConflictsExposeNoActiveSlotMessage() throws Exception {
        OwnerWalkInCommand command = new OwnerWalkInCommand(
                "walk-in", RESTAURANT_ID, OWNER_ID, "Guest", "0901234567", 2, null);
        given(commandUseCase.createWalkIn(command))
                .willReturn(new OwnerWalkInResult(
                        reservation(ReservationStatus.CONFIRMED, VisitStatus.ARRIVED), true))
                .willThrow(new com.sibang.hankki.reservation.application.exception.NoActiveBookingSlotException());
        String body = "{\"customerName\":\"Guest\",\"customerPhone\":\"0901234567\",\"partySize\":2}";
        MockHttpSession owner = login("owner");

        mockMvc.perform(post("/api/owner/reservations/walk-ins")
                        .with(csrf()).session(owner).header("Idempotency-Key", "walk-in")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/owner/reservations/walk-ins")
                        .with(csrf()).session(owner).header("Idempotency-Key", "walk-in")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("No current service slot is available"));
    }

    @Test
    void walkInBlocksAnonymousCustomerAndMissingCsrf() throws Exception {
        String body = "{\"customerName\":\"Guest\",\"customerPhone\":\"0901234567\",\"partySize\":2}";
        mockMvc.perform(post("/api/owner/reservations/walk-ins")
                        .with(csrf()).header("Idempotency-Key", "anonymous")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/owner/reservations/walk-ins")
                        .with(csrf()).session(login("customer")).header("Idempotency-Key", "customer")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/walk-ins")
                        .session(login("owner")).header("Idempotency-Key", "owner")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidWalkInInputReturnsBadRequest() throws Exception {
        given(commandUseCase.createWalkIn(org.mockito.ArgumentMatchers.any()))
                .willThrow(new InvalidReservationRequestException("invalid walk-in"));
        for (String body : new String[] {
                "{\"customerName\":\"\",\"customerPhone\":\"0901234567\",\"partySize\":2}",
                "{\"customerName\":\"Guest\",\"customerPhone\":\"\",\"partySize\":2}",
                "{\"customerName\":\"Guest\",\"customerPhone\":\"0901234567\",\"partySize\":0}"
        }) {
            mockMvc.perform(post("/api/owner/reservations/walk-ins")
                            .with(csrf()).session(login("owner")).header("Idempotency-Key", "invalid")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void staffCanDeclineWithAnOptionalReason() throws Exception {
        given(commandUseCase.decline(RESERVATION_ID, RESTAURANT_ID, STAFF_ID, "Fully booked"))
                .willReturn(reservation(ReservationStatus.DECLINED, null));

        mockMvc.perform(post("/api/owner/reservations/{id}/decline", RESERVATION_ID)
                        .with(csrf())
                        .session(login("staff"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Fully booked\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.visitStatus").doesNotExist());
    }

    @Test
    void commandForAnotherRestaurantReturnsNotFound() throws Exception {
        given(commandUseCase.confirm(RESERVATION_ID, RESTAURANT_ID, OWNER_ID))
                .willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(post("/api/owner/reservations/{id}/confirm", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isNotFound());
    }

    @Test
    void unauthenticatedAndCustomerCommandsAreBlocked() throws Exception {
        mockMvc.perform(post("/api/owner/reservations/{id}/confirm", RESERVATION_ID).with(csrf()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/owner/reservations/{id}/confirm", RESERVATION_ID)
                        .with(csrf())
                        .session(login("customer")))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerAndStaffCanCancelUsingSessionScope() throws Exception {
        String reason = "Restaurant closed unexpectedly";
        Reservation cancelled = reservation(ReservationStatus.CANCELLED, null);
        given(commandUseCase.cancel(RESERVATION_ID, RESTAURANT_ID, OWNER_ID, reason)).willReturn(cancelled);
        given(commandUseCase.cancel(RESERVATION_ID, RESTAURANT_ID, STAFF_ID, reason)).willReturn(cancelled);

        for (String userid : new String[] {"owner", "staff"}) {
            mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                            .with(csrf())
                            .session(login(userid))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"" + reason + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"))
                    .andExpect(jsonPath("$.visitStatus").doesNotExist());
        }

        verify(commandUseCase).cancel(RESERVATION_ID, RESTAURANT_ID, OWNER_ID, reason);
        verify(commandUseCase).cancel(RESERVATION_ID, RESTAURANT_ID, STAFF_ID, reason);
    }

    @Test
    void ownerCancellationRequiresCsrfAndOwnerOrStaffRole() throws Exception {
        String body = "{\"reason\":\"Closed\"}";
        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .session(login("owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .with(csrf())
                        .session(login("customer"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerCancellationFromAnotherRestaurantReturnsNotFound() throws Exception {
        given(commandUseCase.cancel(RESERVATION_ID, RESTAURANT_ID, OWNER_ID, "Closed"))
                .willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Closed\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerCancellationRejectsMissingBlankAndLongReason() throws Exception {
        given(commandUseCase.cancel(RESERVATION_ID, RESTAURANT_ID, OWNER_ID, "   "))
                .willThrow(new InvalidReservationRequestException("Cancellation reason is required"));
        String longReason = "x".repeat(501);
        given(commandUseCase.cancel(RESERVATION_ID, RESTAURANT_ID, OWNER_ID, longReason))
                .willThrow(new InvalidReservationRequestException("Cancellation reason is too long"));

        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/owner/reservations/{id}/cancel", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + longReason + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void ownerAndStaffCanCheckInWithoutExposingTokenHash() throws Exception {
        Reservation arrived = reservation(ReservationStatus.CONFIRMED, VisitStatus.ARRIVED);
        given(commandUseCase.checkIn(CHECK_IN_TOKEN, RESTAURANT_ID, OWNER_ID)).willReturn(arrived);
        given(commandUseCase.checkIn(CHECK_IN_TOKEN, RESTAURANT_ID, STAFF_ID)).willReturn(arrived);

        for (String userid : new String[] {"owner", "staff"}) {
            mockMvc.perform(post("/api/owner/check-ins")
                            .with(csrf())
                            .session(login(userid))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"checkInToken\":\"" + CHECK_IN_TOKEN + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.visitStatus").value("ARRIVED"))
                    .andExpect(jsonPath("$.checkInTokenHash").doesNotExist());
        }

        verify(commandUseCase).checkIn(CHECK_IN_TOKEN, RESTAURANT_ID, OWNER_ID);
        verify(commandUseCase).checkIn(CHECK_IN_TOKEN, RESTAURANT_ID, STAFF_ID);
    }

    @Test
    void ownerCheckInRequiresCsrfAndRejectsCustomerRole() throws Exception {
        mockMvc.perform(post("/api/owner/check-ins")
                        .session(login("owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkInToken\":\"" + CHECK_IN_TOKEN + "\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/owner/check-ins")
                        .with(csrf())
                        .session(login("customer"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkInToken\":\"" + CHECK_IN_TOKEN + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerAndStaffCanCheckInByReservationIdUsingSessionScope() throws Exception {
        Reservation arrived = reservation(ReservationStatus.CONFIRMED, VisitStatus.ARRIVED);
        given(commandUseCase.checkIn(RESERVATION_ID, RESTAURANT_ID, OWNER_ID)).willReturn(arrived);
        given(commandUseCase.checkIn(RESERVATION_ID, RESTAURANT_ID, STAFF_ID)).willReturn(arrived);

        for (String userid : new String[] {"owner", "staff"}) {
            mockMvc.perform(post("/api/owner/reservations/{id}/check-in", RESERVATION_ID)
                            .with(csrf())
                            .session(login(userid)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.visitStatus").value("ARRIVED"));
        }

        verify(commandUseCase).checkIn(RESERVATION_ID, RESTAURANT_ID, OWNER_ID);
        verify(commandUseCase).checkIn(RESERVATION_ID, RESTAURANT_ID, STAFF_ID);
    }

    @Test
    void manualCheckInRequiresCsrfAndOwnerOrStaffRole() throws Exception {
        mockMvc.perform(post("/api/owner/reservations/{id}/check-in", RESERVATION_ID)
                        .session(login("owner")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/check-in", RESERVATION_ID)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/owner/reservations/{id}/check-in", RESERVATION_ID)
                        .with(csrf())
                        .session(login("customer")))
                .andExpect(status().isForbidden());
    }

    @Test
    void manualCheckInFromAnotherRestaurantReturnsNotFound() throws Exception {
        given(commandUseCase.checkIn(RESERVATION_ID, RESTAURANT_ID, OWNER_ID))
                .willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(post("/api/owner/reservations/{id}/check-in", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerCanSeatAndStaffCanCompleteUsingSessionScope() throws Exception {
        given(commandUseCase.seat(RESERVATION_ID, RESTAURANT_ID, OWNER_ID))
                .willReturn(reservation(ReservationStatus.CONFIRMED, VisitStatus.SEATED));
        given(commandUseCase.complete(RESERVATION_ID, RESTAURANT_ID, STAFF_ID))
                .willReturn(reservation(ReservationStatus.CONFIRMED, VisitStatus.COMPLETED));

        mockMvc.perform(post("/api/owner/reservations/{id}/seat", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visitStatus").value("SEATED"));
        mockMvc.perform(post("/api/owner/reservations/{id}/complete", RESERVATION_ID)
                        .with(csrf())
                        .session(login("staff")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visitStatus").value("COMPLETED"));

        verify(commandUseCase).seat(RESERVATION_ID, RESTAURANT_ID, OWNER_ID);
        verify(commandUseCase).complete(RESERVATION_ID, RESTAURANT_ID, STAFF_ID);
    }

    @Test
    void visitCommandsRequireCsrfAndOwnerOrStaffRole() throws Exception {
        mockMvc.perform(post("/api/owner/reservations/{id}/seat", RESERVATION_ID)
                        .session(login("owner")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/complete", RESERVATION_ID)
                        .with(csrf())
                        .session(login("customer")))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerAndStaffCanMarkNoShowUsingSessionScope() throws Exception {
        Reservation noShow = reservation(ReservationStatus.CONFIRMED, VisitStatus.NO_SHOW);
        given(commandUseCase.markNoShow(RESERVATION_ID, RESTAURANT_ID, OWNER_ID)).willReturn(noShow);
        given(commandUseCase.markNoShow(RESERVATION_ID, RESTAURANT_ID, STAFF_ID)).willReturn(noShow);

        for (String userid : new String[] {"owner", "staff"}) {
            mockMvc.perform(post("/api/owner/reservations/{id}/no-show", RESERVATION_ID)
                            .with(csrf())
                            .session(login(userid)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CONFIRMED"))
                    .andExpect(jsonPath("$.visitStatus").value("NO_SHOW"));
        }

        verify(commandUseCase).markNoShow(RESERVATION_ID, RESTAURANT_ID, OWNER_ID);
        verify(commandUseCase).markNoShow(RESERVATION_ID, RESTAURANT_ID, STAFF_ID);
    }

    @Test
    void noShowRequiresCsrfAndOwnerOrStaffRole() throws Exception {
        mockMvc.perform(post("/api/owner/reservations/{id}/no-show", RESERVATION_ID)
                        .session(login("owner")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/no-show", RESERVATION_ID)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/owner/reservations/{id}/no-show", RESERVATION_ID)
                        .with(csrf())
                        .session(login("customer")))
                .andExpect(status().isForbidden());
    }

    @Test
    void noShowFromAnotherRestaurantReturnsNotFound() throws Exception {
        given(commandUseCase.markNoShow(RESERVATION_ID, RESTAURANT_ID, OWNER_ID))
                .willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(post("/api/owner/reservations/{id}/no-show", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerCreatesProposalWithCsrfAndResponseIncludesProposal() throws Exception {
        Reservation alternative = reservation(ReservationStatus.ALTERNATIVE_PROPOSED, null);
        ReservationProposal proposal = proposal();
        given(proposalUseCase.create(org.mockito.ArgumentMatchers.any()))
                .willReturn(new ProposalResult(alternative, proposal));

        mockMvc.perform(post("/api/owner/reservations/{id}/proposals", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"proposedDate":"2026-10-14","proposedTime":"18:00",
                                 "message":"Later table","respondBy":"2026-10-14T10:00:00Z"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ALTERNATIVE_PROPOSED"))
                .andExpect(jsonPath("$.alternativeProposal.id").value(proposal.id().toString()))
                .andExpect(jsonPath("$.alternativeProposal.status").value("PENDING"));
    }

    @Test
    void ownerAcceptsCustomerChangeRequestWithSessionScopeAndCsrf() throws Exception {
        UUID requestId = UUID.randomUUID();
        Reservation confirmed = reservation(ReservationStatus.CONFIRMED, VisitStatus.EXPECTED);
        ReservationProposal request = new ReservationProposal(
                requestId, RESERVATION_ID, UUID.randomUUID(),
                Instant.parse("2026-10-20T11:30:00Z"), 2, 3, "Customer request",
                null, ReservationProposalStatus.ACCEPTED,
                com.sibang.hankki.reservation.domain.model.ReservationProposalInitiator.CUSTOMER,
                null, Instant.parse("2026-10-13T02:00:00Z"), OWNER_ID,
                Instant.parse("2026-10-13T03:00:00Z"));
        given(proposalUseCase.acceptChangeRequest(
                RESERVATION_ID, requestId, RESTAURANT_ID, OWNER_ID))
                .willReturn(new ProposalResult(confirmed, request));

        mockMvc.perform(post("/api/owner/reservations/{id}/change-requests/{requestId}/accept",
                        RESERVATION_ID, requestId)
                        .session(login("owner")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/change-requests/{requestId}/accept",
                        RESERVATION_ID, requestId)
                        .with(csrf()).session(login("customer")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/change-requests/{requestId}/accept",
                        RESERVATION_ID, requestId)
                        .with(csrf()).session(login("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alternativeProposal.initiator").value("CUSTOMER"))
                .andExpect(jsonPath("$.alternativeProposal.status").value("ACCEPTED"));
    }

    @Test
    void ownerAndStaffDecidePreOrderWithSessionScopeAndSeeItInResponse() throws Exception {
        given(commandUseCase.acceptPreOrder(RESERVATION_ID, RESTAURANT_ID, OWNER_ID)).willReturn(reservation());
        given(commandUseCase.declinePreOrder(RESERVATION_ID, RESTAURANT_ID, STAFF_ID, "Out of beef"))
                .willReturn(reservation());
        given(preOrderUseCase.find(RESERVATION_ID)).willReturn(Optional.of(new PreOrderView(
                UUID.fromString("80000000-0000-0000-0000-000000000001"), "ACCEPTED", "PAY_AT_RESTAURANT",
                new java.math.BigDecimal("170000.00"), "VND",
                List.of(new com.sibang.hankki.reservation.domain.model.ReservationPreOrder.Item(
                        UUID.fromString("10000000-0000-0000-0000-000000000001"), "Pho bo",
                        new java.math.BigDecimal("85000.00"), 2, new java.math.BigDecimal("170000.00"))),
                null, Instant.parse("2026-10-06T00:00:00Z"))));

        mockMvc.perform(post("/api/owner/reservations/{id}/pre-order/accept", RESERVATION_ID)
                        .session(login("owner")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/{id}/pre-order/accept", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preOrder.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.preOrder.paymentMode").value("PAY_AT_RESTAURANT"))
                .andExpect(jsonPath("$.preOrder.subtotal").value(170000.00))
                .andExpect(jsonPath("$.preOrder.items[0].name").value("Pho bo"))
                .andExpect(jsonPath("$.preOrder.items[0].quantity").value(2))
                .andExpect(jsonPath("$.preOrder.decidedAt").exists());
        mockMvc.perform(post("/api/owner/reservations/{id}/pre-order/decline", RESERVATION_ID)
                        .with(csrf())
                        .session(login("staff"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Out of beef\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/owner/reservations/{id}/pre-order/accept", RESERVATION_ID)
                        .with(csrf())
                        .session(login("customer")))
                .andExpect(status().isForbidden());

        verify(commandUseCase).acceptPreOrder(RESERVATION_ID, RESTAURANT_ID, OWNER_ID);
        verify(commandUseCase).declinePreOrder(RESERVATION_ID, RESTAURANT_ID, STAFF_ID, "Out of beef");
    }

    @Test
    void preOrderErrorsExposeStableCodes() throws Exception {
        given(commandUseCase.acceptPreOrder(RESERVATION_ID, RESTAURANT_ID, OWNER_ID)).willThrow(
                new PreOrderException(PreOrderException.Code.PRE_ORDER_INVALID_STATE, "Pre-order must be SUBMITTED"));
        given(commandUseCase.declinePreOrder(RESERVATION_ID, RESTAURANT_ID, OWNER_ID, null))
                .willThrow(new ReservationNotFoundException(RESERVATION_ID));

        mockMvc.perform(post("/api/owner/reservations/{id}/pre-order/accept", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRE_ORDER_INVALID_STATE"));
        mockMvc.perform(post("/api/owner/reservations/{id}/pre-order/decline", RESERVATION_ID)
                        .with(csrf())
                        .session(login("owner")))
                .andExpect(status().isNotFound());
    }

    private MockHttpSession login(String userid) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("userid", userid)
                        .param("password", PASSWORD))
                .andExpect(status().isNoContent())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private UserEntity user(UUID id, String userid, String role, UUID restaurantId) {
        UserEntity user = org.mockito.Mockito.mock(UserEntity.class);
        given(user.getId()).willReturn(id);
        given(user.getUserid()).willReturn(userid);
        given(user.getPasswordHash()).willReturn(passwordEncoder.encode(PASSWORD));
        given(user.getRole()).willReturn(role);
        given(user.getRestaurantId()).willReturn(restaurantId);
        return user;
    }

    private Reservation reservation() {
        return reservation(ReservationStatus.CONFIRMED, VisitStatus.EXPECTED);
    }

    private Reservation reservation(ReservationStatus status, VisitStatus visitStatus) {
        return new Reservation(
                RESERVATION_ID,
                "SHK-OWNER-1",
                "secret-key",
                "a".repeat(64),
                RESTAURANT_ID,
                UUID.randomUUID(),
                null,
                "Minh Lam",
                "minh@example.com",
                "0900000000",
                Instant.parse("2026-10-05T11:30:00Z"),
                Instant.parse("2026-10-05T13:00:00Z"),
                2,
                status,
                false,
                visitStatus,
                "Window seat",
                "No peanuts",
                null,
                "secret-check-in-hash",
                null,
                null,
                3,
                Instant.parse("2026-10-01T00:00:00Z"),
                Instant.parse("2026-10-02T00:00:00Z"));
    }

    private ReservationProposal proposal() {
        return new ReservationProposal(
                UUID.randomUUID(), RESERVATION_ID, UUID.randomUUID(),
                Instant.parse("2026-10-14T11:00:00Z"), 2, 4, "Later table",
                Instant.parse("2026-10-14T10:00:00Z"), ReservationProposalStatus.PENDING,
                OWNER_ID, Instant.parse("2026-10-13T02:00:00Z"), null, null);
    }
}
