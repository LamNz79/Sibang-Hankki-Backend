package com.sibang.hankki.waitlist.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.waitlist.application.port.in.MemberTokenUseCase;
import com.sibang.hankki.waitlist.application.port.in.MemberTokenUseCase.IssuedMemberToken;
import com.sibang.hankki.waitlist.application.port.in.WaitlistUseCase;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customer")
public class CustomerWaitlistController {

    private final WaitlistUseCase useCase;
    private final MemberTokenUseCase memberTokens;

    public CustomerWaitlistController(WaitlistUseCase useCase, MemberTokenUseCase memberTokens) {
        this.useCase = useCase;
        this.memberTokens = memberTokens;
    }

    @PostMapping("/member-token")
    public IssuedMemberToken memberToken(@AuthenticationPrincipal SessionUser user) {
        return memberTokens.issue(user.id());
    }

    @GetMapping("/waitlist/entries")
    public List<WaitlistEntryResponse> entries(
            @RequestParam(defaultValue = "false") boolean active, @AuthenticationPrincipal SessionUser user) {
        return useCase.customerEntries(user.id(), active).stream().map(WaitlistEntryResponse::from).toList();
    }

    @GetMapping("/waitlist/entries/{id}")
    public WaitlistEntryResponse entry(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return WaitlistEntryResponse.from(useCase.customerEntry(id, user.id()));
    }

    @PostMapping("/waitlist/entries/{id}/cancel")
    public WaitlistEntryResponse cancel(@PathVariable UUID id, @AuthenticationPrincipal SessionUser user) {
        return WaitlistEntryResponse.from(useCase.customerCancel(id, user.id()));
    }
}
