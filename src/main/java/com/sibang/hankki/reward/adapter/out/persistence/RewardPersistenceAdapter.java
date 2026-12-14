package com.sibang.hankki.reward.adapter.out.persistence;

import com.sibang.hankki.reward.application.port.in.RewardUseCase.Activity;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.BirthdayRule;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Program;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.RestaurantRef;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.Reward;
import com.sibang.hankki.reward.application.port.in.RewardUseCase.StampCard;
import com.sibang.hankki.reward.application.port.out.RewardPort;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class RewardPersistenceAdapter implements RewardPort {

    /** Template rules are never listed or claimed, so their own window only has to be open. */
    private static final Timestamp TEMPLATE_UNTIL = Timestamp.from(Instant.parse("9999-12-31T00:00:00Z"));

    private static final String REWARD_COLUMNS =
            "r.title, r.description, r.discount_type, r.discount_value, r.max_discount, r.min_spend";

    private static final String PROGRAM_SELECT = "select p.id, p.goal_visits, p.active, p.reward_rule_id, "
            + "p.updated_at, " + REWARD_COLUMNS + " from reward_programs p join coupon_rules r on r.id = p.reward_rule_id "
            + "where p.restaurant_id = ?";

    private final JdbcTemplate jdbc;

    public RewardPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Program> findProgram(UUID restaurantId) {
        return jdbc.query(PROGRAM_SELECT, (rs, row) -> program(rs), restaurantId).stream().findFirst();
    }

    @Override
    public Optional<Program> lockProgram(UUID restaurantId) {
        return jdbc.query(PROGRAM_SELECT + " for update of p", (rs, row) -> program(rs), restaurantId)
                .stream().findFirst();
    }

    @Override
    public void insertProgram(UUID id, UUID restaurantId, int goalVisits, boolean active, UUID rewardRuleId,
            Instant now) {
        jdbc.update("""
                insert into reward_programs (id, restaurant_id, goal_visits, reward_rule_id, active, created_at,
                    updated_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, id, restaurantId, goalVisits, rewardRuleId, active, Timestamp.from(now), Timestamp.from(now));
    }

    @Override
    public void updateProgram(UUID id, int goalVisits, boolean active, Instant now) {
        jdbc.update("update reward_programs set goal_visits = ?, active = ?, updated_at = ? where id = ?",
                goalVisits, active, Timestamp.from(now), id);
    }

    @Override
    public void insertTemplateRule(UUID id, String kind, UUID restaurantId, Reward reward, BigDecimal budget,
            boolean active, UUID actorUserId, Instant now) {
        jdbc.update("""
                insert into coupon_rules (id, kind, funded_by, restaurant_id, title, description, discount_type,
                    discount_value, max_discount, min_spend, valid_from, valid_until, budget, active, created_by,
                    created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, kind, restaurantId == null ? "PLATFORM" : "RESTAURANT", restaurantId, reward.title(),
                reward.description(), reward.discountType(), reward.discountValue(), reward.maxDiscount(),
                reward.minSpend(), Timestamp.from(now), TEMPLATE_UNTIL, budget, active, actorUserId,
                Timestamp.from(now), Timestamp.from(now));
    }

    @Override
    public void updateTemplateRule(UUID id, Reward reward, BigDecimal budget, boolean active, Instant now) {
        jdbc.update("""
                update coupon_rules set title = ?, description = ?, discount_type = ?, discount_value = ?,
                    max_discount = ?, min_spend = ?, budget = ?, active = ?, updated_at = ?
                where id = ? and kind <> 'STANDARD'
                """, reward.title(), reward.description(), reward.discountType(), reward.discountValue(),
                reward.maxDiscount(), reward.minSpend(), budget, active, Timestamp.from(now), id);
    }

    @Override
    public Optional<BirthdayRule> findBirthdayRule() {
        // The newest one: only one can be active, older inactive ones are history.
        return jdbc.query("select r.id, r.budget, r.active, r.issued_count, " + REWARD_COLUMNS + """
                , used.used_count, used.spent
                from coupon_rules r
                cross join lateral (
                    select count(*) as used_count, coalesce(sum(cr.discount_amount), 0) as spent
                    from coupon_redemptions cr join issued_coupons ic on ic.id = cr.issued_coupon_id
                    where ic.rule_id = r.id and cr.status = 'CONFIRMED') used
                where r.kind = 'BIRTHDAY' order by r.active desc, r.created_at desc limit 1
                """, (rs, row) -> new BirthdayRule(rs.getObject("id", UUID.class), reward(rs),
                        rs.getBigDecimal("budget"), rs.getBoolean("active"), rs.getInt("issued_count"),
                        rs.getInt("used_count"), rs.getBigDecimal("spent")))
                .stream().findFirst();
    }

    @Override
    public Optional<UUID> findActiveBirthdayRuleId() {
        return jdbc.query("select id from coupon_rules where kind = 'BIRTHDAY' and active",
                (rs, row) -> rs.getObject("id", UUID.class)).stream().findFirst();
    }

    @Override
    public int issuedRewards(UUID rewardRuleId, UUID userId) {
        return jdbc.queryForObject("select count(*) from issued_coupons where rule_id = ? and user_id = ?",
                Integer.class, rewardRuleId, userId);
    }

    @Override
    public int cycleStamps(UUID programId, UUID userId, int cycle) {
        return jdbc.queryForObject("""
                select coalesce(sum(delta), 0) from reward_stamps where program_id = ? and user_id = ? and cycle = ?
                """, Integer.class, programId, userId, cycle);
    }

    @Override
    public boolean insertStamp(UUID id, UUID programId, UUID userId, UUID reservationId, int delta, int cycle,
            String completionEventKey, Instant now) {
        return jdbc.update("""
                insert into reward_stamps (id, program_id, user_id, reservation_id, delta, cycle,
                    completion_event_key, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (completion_event_key) do nothing
                """, id, programId, userId, reservationId, delta, cycle, completionEventKey, Timestamp.from(now)) == 1;
    }

    @Override
    public boolean issueCoupon(UUID id, UUID ruleId, UUID userId, Instant validFrom, Instant validUntil,
            String issueKey, Instant now) {
        boolean issued = jdbc.update("""
                insert into issued_coupons (id, rule_id, user_id, valid_from, valid_until, issue_key, created_at)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (issue_key) do nothing
                """, id, ruleId, userId, Timestamp.from(validFrom), Timestamp.from(validUntil), issueKey,
                Timestamp.from(now)) == 1;
        if (issued) {
            jdbc.update("update coupon_rules set issued_count = issued_count + 1 where id = ?", ruleId);
        }
        return issued;
    }

    @Override
    public Optional<BirthDate> findBirthDate(UUID customerId) {
        return jdbc.query("""
                select birth_date, birth_date_set_at from users
                where id = ? and role = 'CUSTOMER' and deleted_at is null
                """, (rs, row) -> {
                    Date date = rs.getDate("birth_date");
                    return new BirthDate(date == null ? null : date.toLocalDate(), instant(rs, "birth_date_set_at"));
                }, customerId).stream().findFirst();
    }

    @Override
    public boolean setBirthDateOnce(UUID customerId, LocalDate birthDate, Instant now) {
        return jdbc.update("""
                update users set birth_date = ?, birth_date_set_at = ?
                where id = ? and role = 'CUSTOMER' and birth_date is null
                """, Date.valueOf(birthDate), Timestamp.from(now), customerId) == 1;
    }

    @Override
    public boolean overwriteBirthDate(UUID customerId, LocalDate birthDate, Instant now) {
        return jdbc.update("""
                update users set birth_date = ?, birth_date_set_at = coalesce(birth_date_set_at, ?)
                where id = ? and role = 'CUSTOMER' and deleted_at is null
                """, Date.valueOf(birthDate), Timestamp.from(now), customerId) == 1;
    }

    @Override
    public List<StampCard> stampCards(UUID customerId) {
        // The current cycle is the number of rewards this program already issued to the customer.
        return jdbc.query("""
                select p.id, p.goal_visits, r.title, rest.id as restaurant_id, rest.slug, rest.name,
                       coalesce((select sum(s.delta) from reward_stamps s
                                 where s.program_id = p.id and s.user_id = ?
                                   and s.cycle = (select count(*) from issued_coupons ic
                                                  where ic.rule_id = p.reward_rule_id and ic.user_id = ?)), 0)
                           as stamps,
                       (select max(s.created_at) from reward_stamps s where s.program_id = p.id and s.user_id = ?)
                           as last_stamp
                from reward_programs p
                join coupon_rules r on r.id = p.reward_rule_id
                join restaurants rest on rest.id = p.restaurant_id
                where exists (select 1 from reward_stamps s where s.program_id = p.id and s.user_id = ?)
                order by last_stamp desc
                """, (rs, row) -> new StampCard(rs.getObject("id", UUID.class),
                        new RestaurantRef(rs.getObject("restaurant_id", UUID.class), rs.getString("slug"),
                                rs.getString("name")),
                        rs.getInt("goal_visits"), Math.max(0, rs.getInt("stamps")), rs.getString("title")),
                customerId, customerId, customerId, customerId);
    }

    @Override
    public Optional<IssuedBirthdayCoupon> latestBirthdayCoupon(UUID customerId, Instant issuedSince) {
        return jdbc.query("""
                select ic.id, r.title, r.active, r.min_spend, ic.valid_from, ic.valid_until,
                       exists (select 1 from coupon_redemptions cr
                               where cr.issued_coupon_id = ic.id and cr.status = 'CONFIRMED') as used
                from issued_coupons ic join coupon_rules r on r.id = ic.rule_id
                where ic.user_id = ? and r.kind = 'BIRTHDAY' and ic.created_at >= ?
                order by ic.created_at desc limit 1
                """, (rs, row) -> new IssuedBirthdayCoupon(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getBoolean("active"), rs.getBoolean("used"), instant(rs, "valid_from"),
                        instant(rs, "valid_until"), rs.getBigDecimal("min_spend")),
                customerId, Timestamp.from(issuedSince)).stream().findFirst();
    }

    @Override
    public List<Activity> recentActivity(UUID customerId, int limit) {
        return jdbc.query("""
                select * from (
                    select s.id, case when s.delta > 0 then 'STAMP_EARNED' else 'STAMP_REVERSED' end as type,
                           rest.name as restaurant_name, s.created_at as occurred_at
                    from reward_stamps s
                    join reward_programs p on p.id = s.program_id
                    join restaurants rest on rest.id = p.restaurant_id
                    where s.user_id = ?
                    union all
                    select ic.id, 'REWARD_ISSUED', coalesce(rest.name, 'Sibang'), ic.created_at
                    from issued_coupons ic
                    join coupon_rules r on r.id = ic.rule_id
                    left join restaurants rest on rest.id = r.restaurant_id
                    where ic.user_id = ? and r.kind in ('STAMP_REWARD', 'BIRTHDAY')
                ) activity
                order by occurred_at desc, id
                limit ?
                """, (rs, row) -> new Activity(rs.getObject("id", UUID.class), rs.getString("type"),
                        rs.getString("restaurant_name"), instant(rs, "occurred_at")),
                customerId, customerId, limit);
    }

    private static Program program(ResultSet rs) throws SQLException {
        return new Program(rs.getObject("id", UUID.class), rs.getInt("goal_visits"), rs.getBoolean("active"),
                rs.getObject("reward_rule_id", UUID.class), reward(rs), instant(rs, "updated_at"));
    }

    private static Reward reward(ResultSet rs) throws SQLException {
        return new Reward(rs.getString("title"), rs.getString("description"), rs.getString("discount_type"),
                rs.getBigDecimal("discount_value"), rs.getBigDecimal("max_discount"), rs.getBigDecimal("min_spend"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
