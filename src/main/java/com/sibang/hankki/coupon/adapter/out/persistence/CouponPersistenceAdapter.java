package com.sibang.hankki.coupon.adapter.out.persistence;

import com.sibang.hankki.coupon.application.model.CouponRule;
import com.sibang.hankki.coupon.application.model.CustomerCoupon;
import com.sibang.hankki.coupon.application.port.in.CouponUseCase.SettlementRow;
import com.sibang.hankki.coupon.application.port.in.ReservationCouponUseCase.ReservationCouponView;
import com.sibang.hankki.coupon.application.port.out.CouponPort;
import com.sibang.hankki.coupon.domain.model.DiscountType;
import com.sibang.hankki.coupon.domain.model.FundedBy;
import com.sibang.hankki.coupon.domain.model.RedemptionStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class CouponPersistenceAdapter implements CouponPort {

    private static final String RULE_COLUMNS = """
            r.id, r.funded_by, r.restaurant_id, r.title, r.description, r.discount_type, r.discount_value,
            r.max_discount, r.min_spend, r.valid_from, r.valid_until, r.issue_limit, r.issued_count, r.budget,
            r.active, r.created_at, r.updated_at
            """;

    // An issued coupon may carry its own validity window (reward and birthday coupons); it wins over the rule's.
    private static final String ISSUED_RULE_COLUMNS = RULE_COLUMNS.replace("r.valid_from, r.valid_until",
            "coalesce(ic.valid_from, r.valid_from) as valid_from, coalesce(ic.valid_until, r.valid_until) as valid_until");

    private static final String COUPON_SELECT = "select ic.id as coupon_id, ic.user_id, ic.created_at as issued_at, "
            + ISSUED_RULE_COLUMNS + """
            , rest.slug as restaurant_slug, rest.name as restaurant_name,
              cr.status as redemption_status, cr.reservation_id, cr.confirmed_at
            from issued_coupons ic
            join coupon_rules r on r.id = ic.rule_id
            left join restaurants rest on rest.id = r.restaurant_id
            left join coupon_redemptions cr on cr.issued_coupon_id = ic.id and cr.status <> 'RELEASED'
            """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public CouponPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    public Optional<UUID> findRestaurantIdBySlug(String slug) {
        return jdbc.query("select id from restaurants where slug = ? and deleted_at is null",
                (rs, row) -> rs.getObject("id", UUID.class), slug).stream().findFirst();
    }

    @Override
    public boolean platformCouponsEnabled(UUID restaurantId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from restaurant_service_settings
                               where restaurant_id = ? and platform_coupons_enabled)
                """, Boolean.class, restaurantId));
    }

    @Override
    public List<CouponRule> findClaimableRules(UUID restaurantId, boolean includePlatform, Instant now) {
        return jdbc.query("select " + RULE_COLUMNS + """
                from coupon_rules r
                where r.kind = 'STANDARD' and r.active and r.valid_from <= ? and r.valid_until > ?
                  and (r.issue_limit is null or r.issued_count < r.issue_limit)
                  and (r.restaurant_id = ? or (? and r.funded_by = 'PLATFORM'))
                order by r.valid_until, r.created_at
                """, (rs, row) -> rule(rs), Timestamp.from(now), Timestamp.from(now), restaurantId, includePlatform);
    }

    @Override
    public Set<UUID> findClaimedRuleIds(UUID userId, Collection<UUID> ruleIds) {
        if (ruleIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(named.query(
                "select rule_id from issued_coupons where user_id = :user and rule_id in (:rules)",
                new MapSqlParameterSource("user", userId).addValue("rules", ruleIds),
                (rs, row) -> rs.getObject("rule_id", UUID.class)));
    }

    @Override
    public List<CouponRule> findRules(FundedBy fundedBy, UUID restaurantId) {
        return jdbc.query("select " + RULE_COLUMNS + """
                from coupon_rules r
                where r.kind = 'STANDARD' and r.funded_by = ? and r.restaurant_id is not distinct from ?
                order by r.created_at desc
                """, (rs, row) -> rule(rs), fundedBy.name(), restaurantId);
    }

    @Override
    public Optional<CouponRule> findRule(UUID ruleId) {
        return jdbc.query("select " + RULE_COLUMNS + " from coupon_rules r where r.id = ? and r.kind = 'STANDARD'",
                (rs, row) -> rule(rs), ruleId).stream().findFirst();
    }

    @Override
    public Optional<CouponRule> lockRule(UUID ruleId) {
        return jdbc.query("select " + RULE_COLUMNS + " from coupon_rules r where r.id = ? for update",
                (rs, row) -> rule(rs), ruleId).stream().findFirst();
    }

    @Override
    public Optional<CouponRule> lockStandardRule(UUID ruleId) {
        return jdbc.query("select " + RULE_COLUMNS
                        + " from coupon_rules r where r.id = ? and r.kind = 'STANDARD' for update",
                (rs, row) -> rule(rs), ruleId).stream().findFirst();
    }

    @Override
    public void insertRule(CouponRule rule, UUID actorUserId) {
        jdbc.update("""
                insert into coupon_rules (id, funded_by, restaurant_id, title, description, discount_type,
                    discount_value, max_discount, min_spend, valid_from, valid_until, issue_limit, budget, active,
                    created_by, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rule.id(), rule.fundedBy().name(), rule.restaurantId(), rule.title(), rule.description(),
                rule.discountType().name(), rule.discountValue(), rule.maxDiscount(), rule.minSpend(),
                Timestamp.from(rule.validFrom()), Timestamp.from(rule.validUntil()), rule.issueLimit(), rule.budget(),
                rule.active(), actorUserId, Timestamp.from(rule.createdAt()), Timestamp.from(rule.updatedAt()));
    }

    @Override
    public void updateRule(CouponRule rule, Instant now) {
        jdbc.update("""
                update coupon_rules set title = ?, description = ?, discount_type = ?, discount_value = ?,
                    max_discount = ?, min_spend = ?, valid_from = ?, valid_until = ?, issue_limit = ?, budget = ?,
                    active = ?, updated_at = ?
                where id = ?
                """, rule.title(), rule.description(), rule.discountType().name(), rule.discountValue(),
                rule.maxDiscount(), rule.minSpend(), Timestamp.from(rule.validFrom()),
                Timestamp.from(rule.validUntil()), rule.issueLimit(), rule.budget(), rule.active(),
                Timestamp.from(now), rule.id());
    }

    @Override
    public boolean insertIssuedCoupon(UUID id, UUID ruleId, UUID userId, Instant now) {
        return jdbc.update("""
                insert into issued_coupons (id, rule_id, user_id, created_at) values (?, ?, ?, ?)
                on conflict (rule_id, user_id) where issue_key is null do nothing
                """, id, ruleId, userId, Timestamp.from(now)) == 1;
    }

    @Override
    public boolean incrementIssuedCount(UUID ruleId, Instant now) {
        return jdbc.update("""
                update coupon_rules set issued_count = issued_count + 1
                where id = ? and active and valid_from <= ? and valid_until > ?
                  and (issue_limit is null or issued_count < issue_limit)
                """, ruleId, Timestamp.from(now), Timestamp.from(now)) == 1;
    }

    @Override
    public List<CustomerCoupon> findCustomerCoupons(UUID userId, UUID couponId) {
        return jdbc.query(COUPON_SELECT + """
                where ic.user_id = ? and (?::uuid is null or ic.id = ?)
                order by ic.created_at desc, ic.id
                """, (rs, row) -> customerCoupon(rs), userId, couponId, couponId);
    }

    @Override
    public void deleteIssuedCoupon(UUID couponId) {
        jdbc.update("delete from issued_coupons where id = ?", couponId);
    }

    @Override
    public boolean lockIssuedCoupon(UUID couponId, UUID userId) {
        return !jdbc.queryForList("select id from issued_coupons where id = ? and user_id = ? for update",
                couponId, userId).isEmpty();
    }

    @Override
    public Optional<ReservationState> lockReservation(UUID reservationId, UUID customerId, UUID restaurantId) {
        return jdbc.query("""
                select id, restaurant_id, starts_at, status, visit_status from reservations
                where id = ? and (?::uuid is null or customer_id = ?) and (?::uuid is null or restaurant_id = ?)
                for update
                """, (rs, row) -> new ReservationState(rs.getObject("id", UUID.class),
                        rs.getObject("restaurant_id", UUID.class), instant(rs, "starts_at"), rs.getString("status"),
                        rs.getString("visit_status")),
                reservationId, customerId, customerId, restaurantId, restaurantId).stream().findFirst();
    }

    @Override
    public Optional<Redemption> lockActiveRedemption(UUID reservationId) {
        return jdbc.query("select cr.id as redemption_id, cr.issued_coupon_id, cr.status, " + ISSUED_RULE_COLUMNS + """
                from coupon_redemptions cr
                join issued_coupons ic on ic.id = cr.issued_coupon_id
                join coupon_rules r on r.id = ic.rule_id
                where cr.reservation_id = ? and cr.status <> 'RELEASED'
                for update of cr
                """, (rs, row) -> new Redemption(rs.getObject("redemption_id", UUID.class),
                        rs.getObject("issued_coupon_id", UUID.class), RedemptionStatus.valueOf(rs.getString("status")),
                        rule(rs)), reservationId).stream().findFirst();
    }

    @Override
    public void insertRedemption(UUID id, UUID couponId, UUID reservationId, Instant now) {
        jdbc.update("""
                insert into coupon_redemptions (id, issued_coupon_id, reservation_id, status, created_at)
                values (?, ?, ?, 'APPLIED', ?)
                """, id, couponId, reservationId, Timestamp.from(now));
    }

    @Override
    public void release(UUID redemptionId, String reason, Instant now) {
        jdbc.update("""
                update coupon_redemptions set status = 'RELEASED', release_reason = ?, released_at = ?
                where id = ? and status = 'APPLIED'
                """, reason, Timestamp.from(now), redemptionId);
    }

    @Override
    public void confirm(
            UUID redemptionId, BigDecimal billAmount, BigDecimal discountAmount, UUID actorUserId, Instant now) {
        jdbc.update("""
                update coupon_redemptions
                set status = 'CONFIRMED', bill_amount = ?, discount_amount = ?, confirmed_by = ?, confirmed_at = ?
                where id = ? and status = 'APPLIED'
                """, billAmount, discountAmount, actorUserId, Timestamp.from(now), redemptionId);
    }

    @Override
    public BigDecimal confirmedDiscountTotal(UUID ruleId) {
        return jdbc.queryForObject("""
                select coalesce(sum(cr.discount_amount), 0) from coupon_redemptions cr
                join issued_coupons ic on ic.id = cr.issued_coupon_id
                where ic.rule_id = ? and cr.status = 'CONFIRMED'
                """, BigDecimal.class, ruleId);
    }

    @Override
    public Map<UUID, ReservationCouponView> findReservationCoupons(Collection<UUID> reservationIds) {
        Map<UUID, ReservationCouponView> result = new LinkedHashMap<>();
        named.query("""
                select cr.reservation_id, cr.issued_coupon_id, cr.status, cr.bill_amount, cr.discount_amount,
                       r.title, r.funded_by, r.discount_type, r.discount_value, r.max_discount, r.min_spend
                from coupon_redemptions cr
                join issued_coupons ic on ic.id = cr.issued_coupon_id
                join coupon_rules r on r.id = ic.rule_id
                where cr.reservation_id in (:ids) and cr.status <> 'RELEASED'
                """, new MapSqlParameterSource("ids", reservationIds), rs -> {
                    result.put(rs.getObject("reservation_id", UUID.class), new ReservationCouponView(
                            rs.getObject("issued_coupon_id", UUID.class), rs.getString("title"),
                            FundedBy.valueOf(rs.getString("funded_by")),
                            DiscountType.valueOf(rs.getString("discount_type")), rs.getBigDecimal("discount_value"),
                            rs.getBigDecimal("max_discount"), rs.getBigDecimal("min_spend"),
                            RedemptionStatus.valueOf(rs.getString("status")), rs.getBigDecimal("bill_amount"),
                            rs.getBigDecimal("discount_amount")));
                });
        return result;
    }

    @Override
    public List<SettlementRow> settlement(Instant from, Instant to) {
        return jdbc.query("""
                select rest.id, rest.slug, rest.name, count(*) as redemption_count,
                       sum(cr.discount_amount) as discount_total
                from coupon_redemptions cr
                join issued_coupons ic on ic.id = cr.issued_coupon_id
                join coupon_rules r on r.id = ic.rule_id
                join reservations res on res.id = cr.reservation_id
                join restaurants rest on rest.id = res.restaurant_id
                where cr.status = 'CONFIRMED' and r.funded_by = 'PLATFORM'
                  and cr.confirmed_at >= ? and cr.confirmed_at < ?
                group by rest.id, rest.slug, rest.name
                order by rest.name, rest.id
                """, (rs, row) -> new SettlementRow(rs.getObject("id", UUID.class), rs.getString("slug"),
                        rs.getString("name"), rs.getLong("redemption_count"), rs.getBigDecimal("discount_total")),
                Timestamp.from(from), Timestamp.from(to));
    }

    private static CouponRule rule(ResultSet rs) throws SQLException {
        return new CouponRule(rs.getObject("id", UUID.class), FundedBy.valueOf(rs.getString("funded_by")),
                rs.getObject("restaurant_id", UUID.class), rs.getString("title"), rs.getString("description"),
                DiscountType.valueOf(rs.getString("discount_type")), rs.getBigDecimal("discount_value"),
                rs.getBigDecimal("max_discount"), rs.getBigDecimal("min_spend"), instant(rs, "valid_from"),
                instant(rs, "valid_until"), (Integer) rs.getObject("issue_limit"), rs.getInt("issued_count"),
                rs.getBigDecimal("budget"), rs.getBoolean("active"), instant(rs, "created_at"),
                instant(rs, "updated_at"));
    }

    private static CustomerCoupon customerCoupon(ResultSet rs) throws SQLException {
        CouponRule rule = rule(rs);
        String redemption = rs.getString("redemption_status");
        return new CustomerCoupon(rs.getObject("coupon_id", UUID.class), rs.getObject("user_id", UUID.class), rule,
                rule.restaurantId() == null ? null : new CustomerCoupon.RestaurantRef(
                        rule.restaurantId(), rs.getString("restaurant_slug"), rs.getString("restaurant_name")),
                instant(rs, "issued_at"), redemption == null ? null : RedemptionStatus.valueOf(redemption),
                rs.getObject("reservation_id", UUID.class), instant(rs, "confirmed_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
