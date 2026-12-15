package com.sibang.hankki.community.application.port.out;

import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.model.CommunityPost.Restaurant;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CommunityPort {

    /** ACTIVE and not deleted: what guests can open. */
    Optional<UUID> findVisibleRestaurantId(String slug);

    /** Any approval status, not deleted. */
    Optional<Restaurant> findRestaurant(UUID id);

    List<CommunityPost> findLivePosts(UUID restaurantId, Instant now, int limit);

    /** Last updated first. restaurantId null lists all. */
    List<CommunityPost> findPosts(UUID restaurantId);

    /** Locks the post row (FOR UPDATE). */
    Optional<CommunityPost> lockPost(UUID id);

    void insert(CommunityPost post, UUID actorUserId);

    void update(CommunityPost post);
}
