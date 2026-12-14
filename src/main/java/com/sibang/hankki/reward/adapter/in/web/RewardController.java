package com.sibang.hankki.reward.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.reward.application.port.in.RewardUseCase;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.BirthdayRule;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.BirthdayRuleCommand;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Program;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.ProgramCommand;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.RewardsSummary;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Customer rewards, the owner's stamp program (edit is OWNER-only in SecurityConfig) and the admin birthday coupon.
 */
@RestController
public class RewardController {

    private final RewardUseCase useCase;

    public RewardController(RewardUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping("/api/customer/rewards")
    public RewardsSummary summary(@AuthenticationPrincipal SessionUser user) {
        return useCase.summary(user.id());
    }

    @PutMapping("/api/customer/rewards/birth-date")
    public ResponseEntity<Void> setBirthDate(
            @RequestBody BirthDateRequest request, @AuthenticationPrincipal SessionUser user) {
        useCase.setBirthDate(user.id(), request == null ? null : request.birthDate());
        return ResponseEntity.noContent().build();
    }

    /** 204 when the restaurant has no program yet. */
    @GetMapping("/api/owner/reward-program")
    public ResponseEntity<Program> program(@AuthenticationPrincipal SessionUser user) {
        Program program = useCase.program(user.restaurantId());
        return program == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(program);
    }

    @PutMapping("/api/owner/reward-program")
    public Program saveProgram(@RequestBody ProgramCommand request, @AuthenticationPrincipal SessionUser user) {
        return useCase.saveProgram(user.restaurantId(), user.id(), request);
    }

    /** 204 when the birthday coupon was not set up yet. */
    @GetMapping("/api/admin/rewards/birthday")
    public ResponseEntity<BirthdayRule> birthdayRule() {
        BirthdayRule rule = useCase.birthdayRule();
        return rule == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(rule);
    }

    @PutMapping("/api/admin/rewards/birthday")
    public BirthdayRule saveBirthdayRule(
            @RequestBody BirthdayRuleCommand request, @AuthenticationPrincipal SessionUser user) {
        return useCase.saveBirthdayRule(user.id(), request);
    }

    @PutMapping("/api/admin/customers/{id}/birth-date")
    public ResponseEntity<Void> adminSetBirthDate(@PathVariable UUID id, @RequestBody BirthDateRequest request) {
        useCase.adminSetBirthDate(id, request == null ? null : request.birthDate());
        return ResponseEntity.noContent().build();
    }

    public record BirthDateRequest(LocalDate birthDate) {
    }
}
