package com.sibang.hankki.community.adapter.out.persistence;

import com.sibang.hankki.community.application.model.CommunityPost;
import com.sibang.hankki.community.application.model.CommunityPost.Coupon;
import com.sibang.hankki.community.application.model.CommunityPost.Restaurant;
import com.sibang.hankki.community.application.port.out.CommunityPort;
import com.sibang.hankki.community.domain.model.PostAction;
import com.sibang.hankki.community.domain.model.PostStatus;
import com.sibang.hankki.community.domain.model.PostType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class CommunityPersistenceAdapter implements CommunityPort {

    private static final String POST_SELECT = """
            select p.id, p.type, p.status, p.title, p.body, p.image_url, p.action, p.publish_at, p.updated_at,
                   r.id as restaurant_id, r.slug, r.name, c.id as coupon_id, c.title as coupon_title, c.valid_until
            from community_posts p
            join restaurants r on r.id = p.restaurant_id
            left join coupon_rules c on c.id = p.coupon_rule_id
            """;

    private final JdbcTemplate jdbc;

    public CommunityPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> findVisibleRestaurantId(String slug) {
        return jdbc.query(
                "select id from restaurants where slug = ? and deleted_at is null and approval_status = 'ACTIVE'",
                (rs, row) -> rs.getObject("id", UUID.class), slug).stream().findFirst();
    }

    @Override
    public Optional<Restaurant> findRestaurant(UUID id) {
        return jdbc.query("select id, slug, name from restaurants where id = ? and deleted_at is null",
                (rs, row) -> new Restaurant(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name")),
                id).stream().findFirst();
    }

    @Override
    public List<CommunityPost> findLivePosts(UUID restaurantId, Instant now, int limit) {
        return jdbc.query(POST_SELECT + """
                where p.restaurant_id = ? and p.status = 'PUBLISHED' and p.publish_at <= ?
                order by p.publish_at desc, p.id
                limit ?
                """, (rs, row) -> post(rs), restaurantId, Timestamp.from(now), limit);
    }

    @Override
    public List<CommunityPost> findPosts(UUID restaurantId) {
        String order = " order by p.updated_at desc, p.id";
        return restaurantId == null
                ? jdbc.query(POST_SELECT + order, (rs, row) -> post(rs))
                : jdbc.query(POST_SELECT + " where p.restaurant_id = ?" + order, (rs, row) -> post(rs), restaurantId);
    }

    @Override
    public Optional<CommunityPost> lockPost(UUID id) {
        return jdbc.query(POST_SELECT + " where p.id = ? for update of p", (rs, row) -> post(rs), id)
                .stream().findFirst();
    }

    @Override
    public void insert(CommunityPost post, UUID actorUserId) {
        jdbc.update("""
                insert into community_posts (id, restaurant_id, created_by, type, status, title, body, image_url,
                    action, coupon_rule_id, publish_at, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, post.id(), post.restaurant().id(), actorUserId, post.type().name(), post.status().name(),
                post.title(), post.body(), post.imageUrl(), post.action().name(), couponId(post),
                timestamp(post.publishAt()), timestamp(post.updatedAt()), timestamp(post.updatedAt()));
    }

    @Override
    public void update(CommunityPost post) {
        jdbc.update("""
                update community_posts
                set type = ?, status = ?, title = ?, body = ?, image_url = ?, action = ?, coupon_rule_id = ?,
                    publish_at = ?, updated_at = ?
                where id = ?
                """, post.type().name(), post.status().name(), post.title(), post.body(), post.imageUrl(),
                post.action().name(), couponId(post), timestamp(post.publishAt()), timestamp(post.updatedAt()),
                post.id());
    }

    private static CommunityPost post(ResultSet rs) throws SQLException {
        UUID couponId = rs.getObject("coupon_id", UUID.class);
        Timestamp publishAt = rs.getTimestamp("publish_at");
        return new CommunityPost(
                rs.getObject("id", UUID.class),
                new Restaurant(rs.getObject("restaurant_id", UUID.class), rs.getString("slug"), rs.getString("name")),
                PostType.valueOf(rs.getString("type")),
                PostStatus.valueOf(rs.getString("status")),
                rs.getString("title"),
                rs.getString("body"),
                rs.getString("image_url"),
                PostAction.valueOf(rs.getString("action")),
                couponId == null ? null
                        : new Coupon(couponId, rs.getString("coupon_title"), rs.getTimestamp("valid_until").toInstant()),
                publishAt == null ? null : publishAt.toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static UUID couponId(CommunityPost post) {
        return post.coupon() == null ? null : post.coupon().id();
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }
}
