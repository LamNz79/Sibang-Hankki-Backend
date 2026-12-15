package com.sibang.hankki.community.adapter.in.web;

import com.sibang.hankki.auth.SessionUser;
import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.port.in.CommunityUseCase;
import com.sibang.hankki.community.application.port.in.CommunityUseCase.PostCommand;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** System Admin writes every post. There is no delete: a post is hidden instead. */
@RestController
@RequestMapping("/api/admin/community/posts")
public class AdminCommunityController {

    private final CommunityUseCase useCase;

    public AdminCommunityController(CommunityUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping
    public List<CommunityPost> posts(@RequestParam(required = false) UUID restaurantId) {
        return useCase.posts(restaurantId);
    }

    @PostMapping
    public ResponseEntity<CommunityPost> create(
            @RequestBody PostCommand request, @AuthenticationPrincipal SessionUser user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(useCase.create(user.id(), request));
    }

    @PutMapping("/{id}")
    public CommunityPost update(@PathVariable UUID id, @RequestBody PostCommand request) {
        return useCase.update(id, request);
    }
}
