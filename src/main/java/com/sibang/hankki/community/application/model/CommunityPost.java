package com.sibang.hankki.community.application.model;

import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostStatus;
import com.sibang.hankki.community.domain.model.PostType;
import java.time.Instant;
import java.util.UUID;

/** coupon is set only when action is COUPON, publishAt only once the post has been published or scheduled. */
public record CommunityPost(
        UUID id,
        Restaurant restaurant,
        PostType type,
        PostStatus status,
        String title,
        String body,
        String imageUrl,
        PostAction action,
        Coupon coupon,
        Instant publishAt,
        Instant updatedAt) {

    public record Restaurant(UUID id, String slug, String name) {
    }

    /** id is the coupon rule's. validUntil is exclusive. */
    public record Coupon(UUID id, String title, Instant validUntil) {
    }
}
