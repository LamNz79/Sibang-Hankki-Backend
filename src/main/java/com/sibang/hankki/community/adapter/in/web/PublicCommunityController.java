package com.sibang.hankki.community.adapter.in.web;

import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.model.CommunityPost.Coupon;
import com.sibang.hankki.community.application.port.in.CommunityUseCase;
import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PublicCommunityController {

    private final CommunityUseCase useCase;

    public PublicCommunityController(CommunityUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping("/api/restaurants/{slug}/posts")
    public List<PublicPostResponse> posts(@PathVariable String slug) {
        return useCase.restaurantPosts(slug).stream().map(PublicPostResponse::from).toList();
    }

    public record PublicPostResponse(
            UUID id, PostType type, String title, String body, String imageUrl, PostAction action, Coupon coupon,
            Instant publishAt) {

        static PublicPostResponse from(CommunityPost post) {
            return new PublicPostResponse(post.id(), post.type(), post.title(), post.body(), post.imageUrl(),
                    post.action(), post.coupon(), post.publishAt());
        }
    }
}
