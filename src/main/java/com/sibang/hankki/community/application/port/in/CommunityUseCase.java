package com.sibang.hankki.community.application.port.in;

import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostStatus;
import com.sibang.hankki.community.domain.model.PostType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface CommunityUseCase {

    /** Live posts of a publicly visible restaurant, newest first. A coupon guests can no longer get is left out. */
    List<CommunityPost> restaurantPosts(String slug);

    /** restaurantId null lists every restaurant's posts. */
    List<CommunityPost> posts(UUID restaurantId);

    CommunityPost create(UUID actorUserId, PostCommand command);

    CommunityPost update(UUID id, PostCommand command);

    /** publishAt null means now. It is ignored for DRAFT and HIDDEN. */
    record PostCommand(
            UUID restaurantId,
            PostType type,
            PostStatus status,
            String title,
            String body,
            String imageUrl,
            PostAction action,
            UUID couponRuleId,
            OffsetDateTime publishAt) {
    }
}
