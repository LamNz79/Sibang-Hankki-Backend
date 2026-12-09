package com.sibang.hankki.coupon.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.coupon.adapter.in.web.CouponResponses.PublicCouponResponse;
import com.sibang.hankki.coupon.adapter.in.web.CouponResponses.WalletCouponResponse;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CustomerCouponController {

    private final CouponUseCase useCase;

    public CustomerCouponController(CouponUseCase useCase) {
        this.useCase = useCase;
    }

    /** Public; claimed is added when a customer is signed in. */
    @GetMapping("/api/restaurants/{slug}/coupons")
    public List<PublicCouponResponse> restaurantCoupons(
            @PathVariable String slug, @AuthenticationPrincipal SessionUser user) {
        UUID customerId = user != null && "CUSTOMER".equals(user.role()) ? user.id() : null;
        return useCase.restaurantCoupons(slug, customerId).stream().map(PublicCouponResponse::from).toList();
    }

    @GetMapping("/api/customer/coupons")
    public List<WalletCouponResponse> coupons(@AuthenticationPrincipal SessionUser user) {
        return useCase.customerCoupons(user.id()).stream().map(WalletCouponResponse::from).toList();
    }

    @GetMapping("/api/customer/coupons/{id}")
    public WalletCouponResponse coupon(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return WalletCouponResponse.from(useCase.customerCoupon(id, user.id()));
    }

    @PostMapping("/api/customer/coupons/claim")
    public WalletCouponResponse claim(@RequestBody ClaimRequest request, @AuthenticationPrincipal SessionUser user) {
        return WalletCouponResponse.from(useCase.claim(request.ruleId(), user.id()));
    }

    @PutMapping("/api/customer/account/reservations/{id}/coupon")
    public ReservationCouponView attach(
            @PathVariable UUID id, @RequestBody AttachRequest request, @AuthenticationPrincipal SessionUser user) {
        return useCase.attach(id, user.id(), request.couponId());
    }

    @DeleteMapping("/api/customer/account/reservations/{id}/coupon")
    public ResponseEntity<Void> detach(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        useCase.detach(id, user.id());
        return ResponseEntity.noContent().build();
    }

    public record ClaimRequest(UUID ruleId) {
    }

    public record AttachRequest(UUID couponId) {
    }
}
