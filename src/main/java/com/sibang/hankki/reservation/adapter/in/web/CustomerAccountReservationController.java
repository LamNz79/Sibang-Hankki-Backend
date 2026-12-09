package com.sibang.hankki.reservation.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.reservation.application.port.in.CustomerAccountReservationUseCase;
import com.sibang.hankki.reservation.application.port.in.CustomerAccountReservationUseCase.CustomerAccountReservation;
import com.sibang.hankki.reservation.application.port.in.ReservationProposalUseCase;
import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase;
import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase.PreOrderView;
import com.sibang.hankki.reservation.domain.model.ReservationProposal;
import com.sibang.hankki.reservation.domain.model.Reservation;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customer/account/reservations")
public class CustomerAccountReservationController {

    private final CustomerAccountReservationUseCase useCase;
    private final ReservationProposalUseCase proposalUseCase;
    private final ReservationPreOrderUseCase preOrderUseCase;
    private final ReservationCouponUseCase couponUseCase;

    public CustomerAccountReservationController(
            CustomerAccountReservationUseCase useCase,
            ReservationProposalUseCase proposalUseCase,
            ReservationPreOrderUseCase preOrderUseCase,
            ReservationCouponUseCase couponUseCase) {
        this.useCase = useCase;
        this.proposalUseCase = proposalUseCase;
        this.preOrderUseCase = preOrderUseCase;
        this.couponUseCase = couponUseCase;
    }

    @GetMapping
    public List<CustomerAccountReservationResponse> findAll(@AuthenticationPrincipal SessionUser user) {
        List<CustomerAccountReservation> views = useCase.findAccountReservations(user.id());
        List<UUID> ids = views.stream().map(view -> view.reservation().id()).toList();
        Map<UUID, PreOrderView> preOrders = preOrderUseCase.findAll(ids);
        Map<UUID, ReservationCouponView> coupons = couponUseCase.findAll(ids);
        return views.stream()
                .map(view -> CustomerAccountReservationResponse.from(
                        view, null, preOrders.get(view.reservation().id()), coupons.get(view.reservation().id())))
                .toList();
    }

    private CustomerAccountReservationResponse response(CustomerAccountReservation view) {
        return response(view, null);
    }

    private CustomerAccountReservationResponse response(
            CustomerAccountReservation view, ReservationProposal proposal) {
        return CustomerAccountReservationResponse.from(
                view, proposal, preOrderUseCase.find(view.reservation().id()).orElse(null),
                couponUseCase.find(view.reservation().id()).orElse(null));
    }

    @GetMapping("/{id}")
    public CustomerAccountReservationResponse findById(
            @PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        var view = useCase.findAccountReservation(id, user.id());
        return response(
                view, proposalUseCase.findLatest(view.reservation().id()).orElse(null));
    }

    @PostMapping("/{id}/cancel")
    public CustomerAccountReservationResponse cancel(
            @PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return response(useCase.cancelAccountReservation(id, user.id()));
    }

    @PostMapping("/{id}/check-in-token")
    public CheckInTokenResponse issueCheckInToken(
            @PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return new CheckInTokenResponse(id, useCase.issueAccountCheckInToken(id, user.id()));
    }

    @PostMapping("/{id}/proposals/{proposalId}/accept")
    public CustomerAccountReservationResponse acceptProposal(
            @PathVariable UUID id,
            @PathVariable UUID proposalId,
            @AuthenticationPrincipal SessionUser user) {
        var result = proposalUseCase.acceptForAccount(id, proposalId, user.id());
        return response(
                useCase.findAccountReservation(result.reservation().id(), user.id()), result.proposal());
    }

    @PostMapping("/{id}/proposals/{proposalId}/decline")
    public CustomerAccountReservationResponse declineProposal(
            @PathVariable UUID id,
            @PathVariable UUID proposalId,
            @AuthenticationPrincipal SessionUser user) {
        var result = proposalUseCase.declineForAccount(id, proposalId, user.id());
        return response(
                useCase.findAccountReservation(result.reservation().id(), user.id()), result.proposal());
    }

    @PostMapping("/{id}/proposals/{proposalId}/request-another-time")
    public CustomerAccountReservationResponse requestAnotherTime(
            @PathVariable UUID id,
            @PathVariable UUID proposalId,
            @RequestBody RequestAnotherTimeRequest request,
            @AuthenticationPrincipal SessionUser user) {
        var reservation = proposalUseCase.requestAnotherTimeForAccount(
                id, proposalId, user.id(), request.requestedDate(), request.requestedTime());
        return response(
                useCase.findAccountReservation(reservation.id(), user.id()));
    }

    @PostMapping("/{id}/change-requests")
    public CustomerAccountReservationResponse requestChange(
            @PathVariable UUID id,
            @RequestBody ReservationChangeRequest request,
            @AuthenticationPrincipal SessionUser user) {
        var result = proposalUseCase.requestChangeForAccount(
                id, user.id(), request.requestedDate(), request.requestedTime(), request.message());
        return response(
                useCase.findAccountReservation(result.reservation().id(), user.id()), result.proposal());
    }

    public record CustomerAccountReservationResponse(
            UUID id,
            String reference,
            String restaurantSlug,
            String restaurantName,
            String restaurantTimezone,
            Instant startsAt,
            Instant endsAt,
            int partySize,
            String status,
            String visitStatus,
            String specialRequest,
            String preOrderNote,
            Instant createdAt,
            Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) AlternativeProposalResponse alternativeProposal,
            PreOrderView preOrder,
            ReservationCouponView coupon) {

        private static CustomerAccountReservationResponse from(
                CustomerAccountReservation view,
                ReservationProposal proposal,
                PreOrderView preOrder,
                ReservationCouponView coupon) {
            Reservation reservation = view.reservation();
            return new CustomerAccountReservationResponse(
                    reservation.id(),
                    reservation.reference(),
                    view.restaurantSlug(),
                    view.restaurantName(),
                    view.restaurantTimezone(),
                    reservation.startsAt(),
                    reservation.endsAt(),
                    reservation.partySize(),
                    reservation.status().name(),
                    reservation.visitStatus() == null ? null : reservation.visitStatus().name(),
                    reservation.specialRequest(),
                    reservation.preOrderNote(),
                    reservation.createdAt(),
                    reservation.updatedAt(),
                    AlternativeProposalResponse.from(proposal),
                    preOrder,
                    coupon);
        }
    }
}
