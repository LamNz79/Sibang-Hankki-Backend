package com.sibang.hankki.coupon.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.coupon.adapter.in.web.CouponResponses.RuleResponse;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.RuleCommand;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Restaurant coupons of the caller's restaurant. Create/edit is OWNER-only (SecurityConfig); the rest OWNER or STAFF. */
@RestController
public class OwnerCouponController {

    private final CouponUseCase useCase;

    public OwnerCouponController(CouponUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping("/api/owner/coupons")
    public List<RuleResponse> rules(@AuthenticationPrincipal SessionUser user) {
        return useCase.restaurantRules(user.restaurantId()).stream().map(RuleResponse::from).toList();
    }

    @PostMapping("/api/owner/coupons")
    public ResponseEntity<RuleResponse> create(
            @RequestBody RuleCommand request, @AuthenticationPrincipal SessionUser user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(RuleResponse.from(
                useCase.createRestaurantRule(user.restaurantId(), user.id(), request)));
    }

    @PutMapping("/api/owner/coupons/{id}")
    public RuleResponse update(
            @PathVariable UUID id, @RequestBody RuleCommand request, @AuthenticationPrincipal SessionUser user) {
        return RuleResponse.from(useCase.updateRestaurantRule(id, user.restaurantId(), request));
    }

    @PostMapping("/api/owner/reservations/{id}/coupon/confirm")
    public ReservationCouponView confirm(
            @PathVariable UUID id, @RequestBody ConfirmRequest request, @AuthenticationPrincipal SessionUser user) {
        return useCase.confirm(id, user.restaurantId(), user.id(), request.billAmount());
    }

    @PostMapping("/api/owner/reservations/{id}/coupon/reject")
    public ResponseEntity<Void> reject(
            @PathVariable UUID id, @RequestBody RejectRequest request, @AuthenticationPrincipal SessionUser user) {
        useCase.reject(id, user.restaurantId(), user.id(), request.reason());
        return ResponseEntity.noContent().build();
    }

    public record ConfirmRequest(BigDecimal billAmount) {
    }

    public record RejectRequest(String reason) {
    }
}
