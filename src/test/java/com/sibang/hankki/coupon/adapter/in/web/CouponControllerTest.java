package com.sibang.hankki.coupon.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sibang.hankki.auth.OwnerSessionUserDetailsService;
import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.auth.config.SecurityConfig;
import com.sibang.hankki.coupon.application.exception.CouponException;
import com.sibang.hankki.coupon.application.model.CouponRule;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.PublicCoupon;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.Settlement;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.SettlementRow;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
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

@WebMvcTest({CustomerCouponController.class, OwnerCouponController.class, AdminCouponController.class})
@Import(SecurityConfig.class)
class CouponControllerTest {

    private static final UUID RESTAURANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID USER_ID = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID RESERVATION_ID = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final String RULE_BODY = """
            {"title":"10% off","discountType":"PERCENT","discountValue":10,"maxDiscount":30000,
             "validFrom":"2026-12-01T00:00:00Z","validUntil":"2027-01-01T00:00:00Z"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CouponUseCase useCase;

    @MockitoBean
    private OwnerSessionUserDetailsService userDetailsService;

    @BeforeEach
    void keepMockSessionsActive() {
        given(userDetailsService.isActive(any(SessionUser.class))).willReturn(true);
    }

    @Test
    void onlyOwnersCreateAndEditRestaurantCoupons() throws Exception {
        UUID ruleId = UUID.randomUUID();
        mockMvc.perform(post("/api/owner/coupons").with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(RULE_BODY))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/owner/coupons/" + ruleId).with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(RULE_BODY))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase);

        given(useCase.createRestaurantRule(eq(RESTAURANT_ID), eq(USER_ID), any())).willReturn(rule());
        mockMvc.perform(post("/api/owner/coupons").with(session("OWNER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(RULE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fundedBy").value("RESTAURANT"))
                .andExpect(jsonPath("$.discountType").value("PERCENT"));
        mockMvc.perform(get("/api/owner/coupons").with(session("STAFF"))).andExpect(status().isOk());
    }

    @Test
    void staffConfirmAtCheckInAndErrorsUseTheCodeBody() throws Exception {
        given(useCase.confirm(RESERVATION_ID, RESTAURANT_ID, USER_ID, new BigDecimal("123456"))).willReturn(
                new ReservationCouponView(UUID.randomUUID(), "10% off", FundedBy.PLATFORM, DiscountType.PERCENT,
                        BigDecimal.TEN, null, null, RedemptionStatus.CONFIRMED, new BigDecimal("123456"),
                        new BigDecimal("12345")));
        given(useCase.confirm(RESERVATION_ID, RESTAURANT_ID, USER_ID, new BigDecimal("5000"))).willThrow(
                new CouponException(CouponException.Code.COUPON_MIN_SPEND, "The bill must be at least 100000 VND"));
        String path = "/api/owner/reservations/" + RESERVATION_ID + "/coupon/confirm";

        mockMvc.perform(post(path).with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"billAmount\":123456}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.discountAmount").value(12345));
        mockMvc.perform(post(path).with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"billAmount\":5000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.code").value("COUPON_MIN_SPEND"))
                .andExpect(jsonPath("$.message").value("The bill must be at least 100000 VND"))
                .andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void publicListShowsClaimedOnlyToSignedInCustomers() throws Exception {
        given(useCase.restaurantCoupons("anan", null)).willReturn(List.of(new PublicCoupon(rule(), null)));
        given(useCase.restaurantCoupons("anan", USER_ID)).willReturn(List.of(new PublicCoupon(rule(), true)));

        mockMvc.perform(get("/api/restaurants/anan/coupons"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("10% off"))
                .andExpect(jsonPath("$[0].claimed").doesNotExist());
        mockMvc.perform(get("/api/restaurants/anan/coupons").with(session("CUSTOMER")))
                .andExpect(jsonPath("$[0].claimed").value(true));
    }

    @Test
    void rolesAreEnforced() throws Exception {
        mockMvc.perform(get("/api/customer/coupons").with(session("OWNER"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/customer/coupons")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/customer/account/reservations/" + RESERVATION_ID + "/coupon")
                        .with(session("STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"couponId\":\"" + USER_ID + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/coupons").with(session("OWNER"))).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/owner/reservations/" + RESERVATION_ID + "/coupon/confirm")
                        .with(session("CUSTOMER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"billAmount\":1}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }

    @Test
    void settlementIsAlsoServedAsCsv() throws Exception {
        given(useCase.settlement("2026-12")).willReturn(new Settlement(YearMonth.of(2026, 12), List.of(
                new SettlementRow(RESTAURANT_ID, "anan", "Anan, \"Saigon\"", 2, new BigDecimal("80000.00"))),
                2, new BigDecimal("80000.00")));

        mockMvc.perform(get("/api/admin/coupons/settlement?month=2026-12").with(session("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-12"))
                .andExpect(jsonPath("$.restaurants[0].redemptionCount").value(2))
                .andExpect(jsonPath("$.totalDiscount").value(80000.00));
        mockMvc.perform(get("/api/admin/coupons/settlement?month=2026-12&format=csv").with(session("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"coupon-settlement-2026-12.csv\""))
                .andExpect(content().string(
                        "month,restaurantId,restaurantSlug,restaurantName,redemptionCount,discountTotal\n"
                                + "2026-12," + RESTAURANT_ID + ",\"anan\",\"Anan, \"\"Saigon\"\"\",2,80000\n"));
    }

    private static CouponRule rule() {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        return new CouponRule(UUID.randomUUID(), FundedBy.RESTAURANT, RESTAURANT_ID, "10% off", null,
                DiscountType.PERCENT, BigDecimal.TEN, new BigDecimal("30000"), null, from,
                Instant.parse("2027-01-01T00:00:00Z"), null, 0, null, true, from, from);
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
