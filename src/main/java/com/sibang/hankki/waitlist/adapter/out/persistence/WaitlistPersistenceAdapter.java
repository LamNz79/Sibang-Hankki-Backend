package com.sibang.hankki.waitlist.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sibang.hankki.waitlist.application.exception.WaitlistException;
import com.sibang.hankki.waitlist.application.exception.WaitlistException.Code;
import com.sibang.hankki.waitlist.application.model.WaitlistEntry;
import com.sibang.hankki.waitlist.application.model.WaitlistRestaurant;
import com.sibang.hankki.waitlist.application.model.WaitlistSettings;
import com.sibang.hankki.waitlist.application.port.out.WaitlistPort;
import com.sibang.hankki.waitlist.domain.model.WaitlistEventType;
import com.sibang.hankki.waitlist.domain.model.WaitlistRegistrationMethod;
import com.sibang.hankki.waitlist.domain.model.WaitlistStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

@Component
public class WaitlistPersistenceAdapter implements WaitlistPort {

    private static final String ACTIVE = "('WAITING', 'CALLED')";

    private static final String ENTRY_SELECT = """
            select e.*, r.slug as restaurant_slug, r.name as restaurant_name, coalesce(u.name, e.guest_name) as customer_name,
                   case when e.status in %s then
                       (select count(*) from waitlist_entries a
                        where a.restaurant_id = e.restaurant_id and a.service_date = e.service_date
                          and a.sequence < e.sequence and a.status in %s)
                   else 0 end as parties_ahead
            from waitlist_entries e
            join restaurants r on r.id = e.restaurant_id
            left join users u on u.id = e.customer_id
            """.formatted(ACTIVE, ACTIVE);

    private static final String RESTAURANT_SELECT = """
            select id, slug, name, cuisine_type, city_slug, coalesce(province_name, city_slug) as city_name, timezone
            from restaurants
            """;

    private static final RowMapper<WaitlistRestaurant> RESTAURANT = (rs, row) -> new WaitlistRestaurant(
            rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
            rs.getString("cuisine_type"), rs.getString("city_slug"), rs.getString("city_name"),
            rs.getString("timezone"));

    private static final RowMapper<WaitlistSettings> SETTINGS = (rs, row) -> new WaitlistSettings(
            rs.getBoolean("waitlist_enabled"), rs.getString("waitlist_queue_prefix"),
            rs.getInt("waitlist_max_calls"));

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public WaitlistPersistenceAdapter(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<WaitlistRestaurant> findRestaurantBySlug(String slug) {
        return jdbc.query(RESTAURANT_SELECT + " where slug = ? and deleted_at is null", RESTAURANT, slug)
                .stream().findFirst();
    }

    @Override
    public Optional<WaitlistRestaurant> findRestaurantById(UUID restaurantId) {
        return jdbc.query(RESTAURANT_SELECT + " where id = ? and deleted_at is null", RESTAURANT, restaurantId)
                .stream().findFirst();
    }

    @Override
    public WaitlistSettings findSettings(UUID restaurantId) {
        return jdbc.query("""
                select waitlist_enabled, waitlist_queue_prefix, waitlist_max_calls
                from restaurant_service_settings where restaurant_id = ?
                """, SETTINGS, restaurantId).stream().findFirst().orElse(WaitlistSettings.DEFAULTS);
    }

    @Override
    public WaitlistSettings lockSettings(UUID restaurantId) {
        // No row means waitlist was never enabled, so there is nothing to serialize.
        return jdbc.query("""
                select waitlist_enabled, waitlist_queue_prefix, waitlist_max_calls
                from restaurant_service_settings where restaurant_id = ? for update
                """, SETTINGS, restaurantId).stream().findFirst().orElse(WaitlistSettings.DEFAULTS);
    }

    @Override
    public Optional<Member> findActiveCustomer(UUID userId) {
        return jdbc.query("""
                select id, phone from users
                where id = ? and role = 'CUSTOMER' and status = 'ACTIVE' and deleted_at is null
                """, (rs, row) -> new Member(rs.getObject("id", UUID.class), rs.getString("phone")), userId)
                .stream().findFirst();
    }

    @Override
    public Optional<WaitlistEntry> findByIdempotencyKey(String idempotencyKey) {
        return jdbc.query(ENTRY_SELECT + " where e.idempotency_key = ?", this::entry, idempotencyKey)
                .stream().findFirst();
    }

    @Override
    public boolean hasActiveEntry(UUID restaurantId, LocalDate serviceDate, String phone, UUID customerId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from waitlist_entries
                               where restaurant_id = ? and service_date = ? and status in %s
                                 and (customer_phone = ? or customer_id = ?))
                """.formatted(ACTIVE), Boolean.class, restaurantId, serviceDate, phone, customerId));
    }

    @Override
    public int nextSequence(UUID restaurantId, LocalDate serviceDate) {
        return jdbc.queryForObject("""
                select coalesce(max(sequence), 0) + 1 from waitlist_entries
                where restaurant_id = ? and service_date = ?
                """, Integer.class, restaurantId, serviceDate);
    }

    @Override
    public void insert(NewEntry entry) {
        try {
            jdbc.update("""
                    insert into waitlist_entries
                        (id, restaurant_id, service_date, sequence, queue_number, party_size, registration_method,
                         customer_id, guest_name, customer_phone, idempotency_key, request_fingerprint, created_at,
                         updated_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, entry.id(), entry.restaurantId(), entry.serviceDate(), entry.sequence(), entry.queueNumber(),
                    entry.partySize(), entry.method().name(), entry.customerId(), entry.guestName(), entry.customerPhone(),
                    entry.idempotencyKey(), entry.requestFingerprint(), Timestamp.from(entry.createdAt()),
                    Timestamp.from(entry.createdAt()));
        } catch (DuplicateKeyException exception) {
            String message = String.valueOf(exception.getMessage());
            if (message.contains("waitlist_entries_active_")) {
                throw new WaitlistException(Code.WAITLIST_ALREADY_QUEUED,
                        "This guest already has an active ticket today");
            }
            if (message.contains("idempotency_key")) {
                throw new WaitlistException(Code.WAITLIST_IDEMPOTENCY_CONFLICT,
                        "idempotencyKey was already used with a different request");
            }
            throw exception;
        }
    }

    @Override
    public Optional<WaitlistEntry> findById(UUID entryId) {
        return jdbc.query(ENTRY_SELECT + " where e.id = ?", this::entry, entryId).stream().findFirst();
    }

    @Override
    public Optional<WaitlistEntry> lockById(UUID entryId) {
        if (jdbc.queryForList("select id from waitlist_entries where id = ? for update", entryId).isEmpty()) {
            return Optional.empty();
        }
        return findById(entryId);
    }

    @Override
    public boolean update(WaitlistEntry entry) {
        return jdbc.update("""
                update waitlist_entries set status = ?, call_count = ?, called_at = ?, seated_at = ?, closed_at = ?,
                    cancel_reason = ?, reservation_id = ?, version = version + 1, updated_at = current_timestamp
                where id = ? and version = ?
                """, entry.status().name(), entry.callCount(), timestamp(entry.calledAt()),
                timestamp(entry.seatedAt()), timestamp(entry.closedAt()), entry.cancelReason(), entry.reservationId(), entry.id(),
                entry.version()) == 1;
    }

    @Override
    public void appendEvent(UUID entryId, WaitlistEventType type, UUID actorUserId, Map<String, Object> metadata) {
        try {
            jdbc.update("""
                    insert into waitlist_events (id, entry_id, event_type, actor_user_id, metadata)
                    values (?, ?, ?, ?, ?::jsonb)
                    """, UUID.randomUUID(), entryId, type.name(), actorUserId,
                    metadata == null || metadata.isEmpty() ? null : objectMapper.writeValueAsString(metadata));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Override
    public List<WaitlistEntry> findByRestaurantAndDay(UUID restaurantId, LocalDate serviceDate) {
        return jdbc.query(ENTRY_SELECT + " where e.restaurant_id = ? and e.service_date = ? order by e.sequence",
                this::entry, restaurantId, serviceDate);
    }

    @Override
    public int countWaiting(UUID restaurantId, LocalDate serviceDate) {
        return jdbc.queryForObject("""
                select count(*) from waitlist_entries
                where restaurant_id = ? and service_date = ? and status = 'WAITING'
                """, Integer.class, restaurantId, serviceDate);
    }

    @Override
    public List<WaitlistEntry> findByCustomer(UUID customerId, boolean activeOnly, Instant now) {
        String filter = activeOnly
                ? " and e.status in " + ACTIVE
                        + " and e.service_date = (cast(? as timestamptz) at time zone r.timezone)::date"
                : "";
        Object[] args = activeOnly ? new Object[] {customerId, Timestamp.from(now)} : new Object[] {customerId};
        return jdbc.query(ENTRY_SELECT + " where e.customer_id = ?" + filter
                + " order by e.created_at desc limit 50", this::entry, args);
    }

    private WaitlistEntry entry(ResultSet rs, int row) throws SQLException {
        return new WaitlistEntry(
                rs.getObject("id", UUID.class),
                rs.getObject("restaurant_id", UUID.class),
                rs.getString("restaurant_slug"),
                rs.getString("restaurant_name"),
                rs.getObject("service_date", LocalDate.class),
                rs.getInt("sequence"),
                rs.getString("queue_number"),
                rs.getInt("party_size"),
                WaitlistRegistrationMethod.valueOf(rs.getString("registration_method")),
                rs.getObject("customer_id", UUID.class),
                rs.getString("customer_name"),
                rs.getString("customer_phone"),
                WaitlistStatus.valueOf(rs.getString("status")),
                rs.getInt("call_count"),
                instant(rs, "called_at"),
                instant(rs, "seated_at"),
                instant(rs, "closed_at"),
                rs.getString("cancel_reason"),
                rs.getString("request_fingerprint"),
                rs.getInt("version"),
                instant(rs, "created_at"),
                rs.getInt("parties_ahead"),
                rs.getObject("reservation_id", UUID.class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }
}
