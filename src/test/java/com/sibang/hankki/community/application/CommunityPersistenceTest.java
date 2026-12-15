package com.sibang.hankki.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sibang.hankki.community.application.exception.CommunityException;
import com.sibang.hankki.community.application.exception.CommunityException.Code;
import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.port.in.CommunityUseCase;
import com.sibang.hankki.community.application.port.in.CommunityUseCase.PostCommand;
import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostStatus;
import com.sibang.hankki.community.domain.model.PostType;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@DirtiesContext
@Transactional
@Import(CommunityPersistenceTest.ClockConfiguration.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class CommunityPersistenceTest {

    private static final Instant NOW = Instant.parse("2026-12-15T05:00:00Z");
    private static final MutableClock CLOCK = new MutableClock();

    @Autowired private CommunityUseCase community;
    @Autowired private JdbcTemplate jdbc;

    private UUID venue;
    private String slug;
    private UUID admin;

    @BeforeEach
    void setUp() {
        CLOCK.now = NOW;
        venue = restaurant("ACTIVE");
        slug = slug(venue);
        admin = UUID.randomUUID();
        jdbc.update("""
                insert into users (id, userid, password_hash, name, role, status)
                values (?, ?, 'unused', 'Community Admin', 'ADMIN', 'ACTIVE')
                """, admin, "cm-" + admin.toString().substring(0, 24));
    }

    @Test
    void guestsSeeOnlyLivePostsOfThatRestaurantNewestFirst() {
        UUID other = restaurant("ACTIVE");
        UUID first = community.create(admin, post(PostStatus.PUBLISHED, null)).id();
        CLOCK.now = NOW.plusSeconds(60);
        UUID second = community.create(admin, post(PostStatus.PUBLISHED, null)).id();
        community.create(admin, post(PostStatus.DRAFT, null));
        community.create(admin, post(other, PostStatus.PUBLISHED, PostAction.NONE, null, null));
        UUID hidden = community.create(admin, post(PostStatus.PUBLISHED, null)).id();
        community.update(hidden, post(PostStatus.HIDDEN, null));

        assertThat(ids(community.restaurantPosts(slug))).containsExactly(second, first);
        assertThat(community.posts(venue)).hasSize(4);
        assertThat(ids(community.posts(null))).contains(first, second, hidden);
    }

    @Test
    void aScheduledPostAppearsAtItsVietnamTime() {
        CommunityPost post = community.create(admin,
                post(PostStatus.PUBLISHED, OffsetDateTime.parse("2026-12-16T09:30:00+07:00")));
        Instant due = Instant.parse("2026-12-16T02:30:00Z");
        assertThat(post.publishAt()).isEqualTo(due);

        CLOCK.now = due.minusSeconds(1);
        assertThat(community.restaurantPosts(slug)).isEmpty();
        CLOCK.now = due;
        assertThat(ids(community.restaurantPosts(slug))).containsExactly(post.id());
    }

    @Test
    void publishDateSurvivesEditingAndHiding() {
        UUID id = community.create(admin, post(PostStatus.PUBLISHED, null)).id();
        CLOCK.now = NOW.plus(Duration.ofDays(2));
        assertThat(community.update(id, post(PostStatus.PUBLISHED, null)).publishAt()).isEqualTo(NOW);
        assertThat(community.update(id, post(PostStatus.HIDDEN, null)).publishAt()).isEqualTo(NOW);
        assertThat(community.update(id, post(PostStatus.PUBLISHED, null)).publishAt()).isEqualTo(NOW);

        // A scheduled post published early, and a draft published later, go out now.
        UUID scheduled = community.create(admin,
                post(PostStatus.PUBLISHED, OffsetDateTime.parse("2026-12-30T00:00:00Z"))).id();
        assertThat(community.update(scheduled, post(PostStatus.PUBLISHED, null)).publishAt()).isEqualTo(CLOCK.now);
        assertThat(community.update(id, post(PostStatus.DRAFT, null)).publishAt()).isNull();
        assertThat(community.update(id, post(PostStatus.PUBLISHED, null)).publishAt()).isEqualTo(CLOCK.now);
    }

    @Test
    void invalidStatesAndRequestsAreRejected() {
        UUID draft = community.create(admin, post(PostStatus.DRAFT, null)).id();
        assertCode(Code.COMMUNITY_POST_STATE, () -> community.update(draft, post(PostStatus.HIDDEN, null)));
        assertCode(Code.COMMUNITY_POST_STATE, () -> community.create(admin, post(PostStatus.HIDDEN, null)));
        UUID other = restaurant("ACTIVE");
        assertCode(Code.COMMUNITY_INVALID_REQUEST, () -> community.update(draft,
                post(other, PostStatus.DRAFT, PostAction.NONE, null, null)));
        assertCode(Code.COMMUNITY_POST_NOT_FOUND, () -> community.update(UUID.randomUUID(), post(PostStatus.DRAFT, null)));
        assertCode(Code.COMMUNITY_RESTAURANT_NOT_FOUND, () -> community.create(admin,
                post(UUID.randomUUID(), PostStatus.DRAFT, PostAction.NONE, null, null)));
        assertCode(Code.COMMUNITY_INVALID_REQUEST, () -> community.create(admin,
                post(venue, PostStatus.DRAFT, PostAction.COUPON, null, null)));
        assertCode(Code.COMMUNITY_INVALID_REQUEST, () -> community.create(admin, text(" ", "Body", null)));
        assertCode(Code.COMMUNITY_INVALID_REQUEST, () -> community.create(admin, text("Title", "b".repeat(2001), null)));
        for (String url : List.of("//evil.test/a.jpg", "https://a.test\\b", "javascript:alert(1)", "/other/a.jpg")) {
            assertCode(Code.COMMUNITY_INVALID_REQUEST, () -> community.create(admin, text("Title", "Body", url)));
        }
        assertThat(community.create(admin, text(" Title ", "Body", "https://a.test/b.jpg")).title()).isEqualTo("Title");
    }

    @Test
    void onlyVisibleRestaurantsHavePublicPosts() {
        assertCode(Code.COMMUNITY_RESTAURANT_NOT_FOUND, () -> community.restaurantPosts("no-such-restaurant"));
        community.create(admin, post(PostStatus.PUBLISHED, null));
        jdbc.update("update restaurants set approval_status = 'SUSPENDED' where id = ?", venue);
        assertCode(Code.COMMUNITY_RESTAURANT_NOT_FOUND, () -> community.restaurantPosts(slug));
        jdbc.update("update restaurants set approval_status = 'ACTIVE', deleted_at = now() where id = ?", venue);
        assertCode(Code.COMMUNITY_RESTAURANT_NOT_FOUND, () -> community.restaurantPosts(slug));
    }

    @Test
    void aPostCarriesOnlyACouponGuestsCanGet() {
        Instant ends = NOW.plus(Duration.ofDays(1));
        UUID own = rule(venue, "STANDARD", ends);
        UUID others = rule(restaurant("ACTIVE"), "STANDARD", ends);
        UUID ended = rule(venue, "STANDARD", NOW);
        UUID template = rule(venue, "STAMP_REWARD", ends);
        UUID platform = rule(null, "STANDARD", ends);
        for (UUID rule : List.of(others, ended, template, platform)) {
            assertCode(Code.COMMUNITY_COUPON_NOT_AVAILABLE, () -> community.create(admin, coupon(PostStatus.PUBLISHED, rule)));
        }
        jdbc.update("insert into restaurant_service_settings (restaurant_id, platform_coupons_enabled) values (?, true)", venue);
        community.create(admin, coupon(PostStatus.DRAFT, platform));

        UUID id = community.create(admin, coupon(PostStatus.PUBLISHED, own)).id();
        assertThat(community.restaurantPosts(slug).get(0).coupon().id()).isEqualTo(own);

        CLOCK.now = ends;
        CommunityPost live = community.restaurantPosts(slug).get(0);
        assertThat(live.coupon()).isNull();
        assertThat(live.action()).isEqualTo(PostAction.COUPON);
        assertThat(community.update(id, coupon(PostStatus.HIDDEN, own)).coupon().id()).isEqualTo(own);
        assertThat(community.restaurantPosts(slug)).isEmpty();
    }

    private PostCommand post(PostStatus status, OffsetDateTime publishAt) {
        return post(venue, status, PostAction.NONE, null, publishAt);
    }

    private PostCommand coupon(PostStatus status, UUID rule) {
        return post(venue, status, PostAction.COUPON, rule, null);
    }

    private static PostCommand post(
            UUID restaurant, PostStatus status, PostAction action, UUID rule, OffsetDateTime publishAt) {
        return new PostCommand(restaurant, PostType.NEWS, status, "Title", "Body", null, action, rule, publishAt);
    }

    private PostCommand text(String title, String body, String imageUrl) {
        return new PostCommand(venue, PostType.NEWS, PostStatus.DRAFT, title, body, imageUrl, PostAction.NONE, null, null);
    }

    private static List<UUID> ids(List<CommunityPost> posts) {
        return posts.stream().map(CommunityPost::id).toList();
    }

    private static void assertCode(Code code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CommunityException.class,
                exception -> assertThat(exception.code()).isEqualTo(code));
    }

    private UUID restaurant(String approvalStatus) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into restaurants (id, slug, name, city_slug, timezone, approval_status) "
                + "values (?, ?, 'Community Venue', 'ho-chi-minh', 'Asia/Ho_Chi_Minh', ?)", id, "cm-" + id, approvalStatus);
        return id;
    }

    private String slug(UUID id) {
        return jdbc.queryForObject("select slug from restaurants where id = ?", String.class, id);
    }

    private UUID rule(UUID restaurant, String kind, Instant validUntil) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into coupon_rules (id, funded_by, restaurant_id, title, discount_type, discount_value,
                    valid_from, valid_until, kind)
                values (?, ?, ?, 'Coupon', 'AMOUNT', 10000, ?, ?, ?)
                """, id, restaurant == null ? "PLATFORM" : "RESTAURANT", restaurant,
                Timestamp.from(NOW.minus(Duration.ofDays(5))), Timestamp.from(validUntil), kind);
        return id;
    }

    static final class MutableClock extends Clock {
        volatile Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class ClockConfiguration {

        @Bean
        @Primary
        Clock communityTestClock() {
            return CLOCK;
        }
    }
}
