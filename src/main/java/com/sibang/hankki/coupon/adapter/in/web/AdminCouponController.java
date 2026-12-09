package com.sibang.hankki.coupon.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.coupon.adapter.in.web.CouponResponses.RuleResponse;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.RuleCommand;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.Settlement;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.SettlementRow;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Sibang-funded (PLATFORM) coupons and their monthly settlement. */
@RestController
@RequestMapping("/api/admin/coupons")
public class AdminCouponController {

    private final CouponUseCase useCase;

    public AdminCouponController(CouponUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping
    public List<RuleResponse> rules() {
        return useCase.platformRules().stream().map(RuleResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<RuleResponse> create(
            @RequestBody RuleCommand request, @AuthenticationPrincipal SessionUser user) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(RuleResponse.from(useCase.createPlatformRule(user.id(), request)));
    }

    @PutMapping("/{id}")
    public RuleResponse update(@PathVariable UUID id, @RequestBody RuleCommand request) {
        return RuleResponse.from(useCase.updatePlatformRule(id, request));
    }

    @GetMapping("/settlement")
    public ResponseEntity<?> settlement(
            @RequestParam(required = false) String month, @RequestParam(required = false) String format) {
        Settlement settlement = useCase.settlement(month);
        if (!"csv".equalsIgnoreCase(format)) {
            return ResponseEntity.ok(settlement);
        }
        StringBuilder csv = new StringBuilder("month,restaurantId,restaurantSlug,restaurantName,redemptionCount,discountTotal\n");
        for (SettlementRow row : settlement.restaurants()) {
            csv.append(settlement.month()).append(',').append(row.restaurantId()).append(',')
                    .append(csvField(row.restaurantSlug())).append(',').append(csvField(row.restaurantName()))
                    .append(',').append(row.redemptionCount()).append(',')
                    .append(row.discountTotal().stripTrailingZeros().toPlainString()).append('\n');
        }
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"coupon-settlement-" + settlement.month() + ".csv\"")
                .body(csv.toString());
    }

    private static String csvField(String value) {
        // Quote every text field; a leading formula character is neutralised for spreadsheet apps.
        String safe = value != null && !value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        return "\"" + (safe == null ? "" : safe.replace("\"", "\"\"")) + "\"";
    }
}
