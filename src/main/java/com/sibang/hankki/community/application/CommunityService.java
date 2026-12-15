package com.sibang.hankki.community.application;

import com.sibang.hankki.community.application.exception.CommunityException;
import com.sibang.hankki.community.application.exception.CommunityException.Code;
import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.model.CommunityPost.Coupon;
import com.sibang.hankki.community.application.model.CommunityPost.Restaurant;
import com.sibang.hankki.community.application.port.in.CommunityUseCase;
import com.sibang.hankki.community.application.port.out.CommunityPort;
import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostStatus;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase;
import com.sibang.hankki.home.application.ImageUrls;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CommunityService implements CommunityUseCase {

    private static final int PUBLIC_LIMIT = 50;
    private static final int MAX_TITLE = 200;
    private static final int MAX_BODY = 2000;
    private static final int MAX_IMAGE_URL = 2000;

    private final CommunityPort port;
    private final CouponUseCase coupons;
    private final Clock clock;

    public CommunityService(CommunityPort port, CouponUseCase coupons, Clock clock) {
        this.port = port;
        this.coupons = coupons;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CommunityPost> restaurantPosts(String slug) {
        UUID restaurantId = port.findVisibleRestaurantId(slug)
                .orElseThrow(() -> new CommunityException(Code.COMMUNITY_RESTAURANT_NOT_FOUND, "Restaurant not found"));
        List<CommunityPost> posts = port.findLivePosts(restaurantId, clock.instant(), PUBLIC_LIMIT);
        if (posts.stream().noneMatch(post -> post.coupon() != null)) {
            return posts;
        }
        Map<UUID, Coupon> available = availableCoupons(slug);
        return posts.stream()
                .map(post -> post.coupon() == null ? post : withCoupon(post, available.get(post.coupon().id())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CommunityPost> posts(UUID restaurantId) {
        return port.findPosts(restaurantId);
    }

    @Override
    @Transactional
    public CommunityPost create(UUID actorUserId, PostCommand command) {
        validate(command);
        Restaurant restaurant = port.findRestaurant(command.restaurantId())
                .orElseThrow(() -> new CommunityException(Code.COMMUNITY_RESTAURANT_NOT_FOUND, "Restaurant not found"));
        CommunityPost post = build(UUID.randomUUID(), restaurant, null, command);
        port.insert(post, actorUserId);
        return post;
    }

    @Override
    @Transactional
    public CommunityPost update(UUID id, PostCommand command) {
        validate(command);
        CommunityPost stored = port.lockPost(id)
                .orElseThrow(() -> new CommunityException(Code.COMMUNITY_POST_NOT_FOUND, "Post not found"));
        if (!stored.restaurant().id().equals(command.restaurantId())) {
            throw invalid("The restaurant of a post cannot be changed");
        }
        CommunityPost post = build(id, stored.restaurant(), stored, command);
        port.update(post);
        return post;
    }

    private CommunityPost build(UUID id, Restaurant restaurant, CommunityPost stored, PostCommand command) {
        // Postgres keeps microseconds; truncating makes the response match what is stored.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return new CommunityPost(id, restaurant, command.type(), command.status(), command.title().strip(),
                command.body().strip(), imageUrl(command.imageUrl()), command.action(),
                coupon(restaurant, stored, command), publishAt(stored, command, now), now);
    }

    private Instant publishAt(CommunityPost stored, PostCommand command, Instant now) {
        if (command.status() == PostStatus.DRAFT) {
            return null;
        }
        Instant current = stored == null ? null : stored.publishAt();
        if (command.status() == PostStatus.HIDDEN) {
            if (current == null) {
                throw new CommunityException(Code.COMMUNITY_POST_STATE, "Only a published post can be hidden");
            }
            return current;
        }
        if (command.publishAt() != null && command.publishAt().toInstant().isAfter(now)) {
            return command.publishAt().toInstant().truncatedTo(ChronoUnit.MICROS);
        }
        // Editing a live post, or showing a hidden one again, must not move it to the top.
        return current != null && !current.isAfter(now) ? current : now;
    }

    private Coupon coupon(Restaurant restaurant, CommunityPost stored, PostCommand command) {
        if (command.action() != PostAction.COUPON) {
            return null;
        }
        // An unchanged coupon is not checked again, so a post whose coupon has ended can still be edited or hidden.
        if (stored != null && stored.coupon() != null && stored.coupon().id().equals(command.couponRuleId())) {
            return stored.coupon();
        }
        Coupon coupon = availableCoupons(restaurant.slug()).get(command.couponRuleId());
        if (coupon == null) {
            throw new CommunityException(Code.COMMUNITY_COUPON_NOT_AVAILABLE,
                    "The coupon is not available at this restaurant now");
        }
        return coupon;
    }

    /** What guests can get at the restaurant now, the same list as its public coupons. */
    private Map<UUID, Coupon> availableCoupons(String slug) {
        return coupons.restaurantCoupons(slug, null).stream()
                .map(coupon -> new Coupon(coupon.rule().id(), coupon.rule().title(), coupon.rule().validUntil()))
                .collect(Collectors.toMap(Coupon::id, Function.identity()));
    }

    private static CommunityPost withCoupon(CommunityPost post, Coupon coupon) {
        return new CommunityPost(post.id(), post.restaurant(), post.type(), post.status(), post.title(), post.body(),
                post.imageUrl(), post.action(), coupon, post.publishAt(), post.updatedAt());
    }

    private static void validate(PostCommand command) {
        if (command == null) {
            throw invalid("Request body is required");
        }
        if (command.restaurantId() == null || command.type() == null || command.status() == null
                || command.action() == null) {
            throw invalid("restaurantId, type, status and action are required");
        }
        requireText(command.title(), "title", MAX_TITLE);
        requireText(command.body(), "body", MAX_BODY);
        if ((command.action() == PostAction.COUPON) != (command.couponRuleId() != null)) {
            throw invalid("couponRuleId is required for the COUPON action and not allowed otherwise");
        }
    }

    private static void requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.strip().length() > maxLength) {
            throw invalid(field + " is required, at most " + maxLength + " characters");
        }
    }

    private static String imageUrl(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String url = value.strip();
        if (url.length() > MAX_IMAGE_URL || !ImageUrls.isValid(url)) {
            throw invalid("imageUrl is invalid");
        }
        return url;
    }

    private static CommunityException invalid(String message) {
        return new CommunityException(Code.COMMUNITY_INVALID_REQUEST, message);
    }
}
