package com.sibang.hankki.reservation.adapter.out.persistence;

import com.sibang.hankki.reservation.application.port.out.ReservationPreOrderPersistencePort;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrder;
import com.sibang.hankki.reservation.domain.model.ReservationPreOrderStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ReservationPreOrderPersistenceAdapter implements ReservationPreOrderPersistencePort {

    private final JdbcTemplate jdbc;

    public ReservationPreOrderPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void create(ReservationPreOrder preOrder) {
        jdbc.update("""
                insert into reservation_pre_orders
                    (id, reservation_id, restaurant_id, status, payment_mode, subtotal, currency)
                values (?, ?, ?, ?, ?, ?, ?)
                """, preOrder.id(), preOrder.reservationId(), preOrder.restaurantId(), preOrder.status().name(),
                preOrder.paymentMode(), preOrder.subtotal(), preOrder.currency());
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < preOrder.items().size(); i++) {
            ReservationPreOrder.Item item = preOrder.items().get(i);
            rows.add(new Object[] {
                    UUID.randomUUID(), preOrder.id(), item.menuId(), item.name(), item.unitPrice(),
                    item.quantity(), item.lineTotal(), preOrder.currency(), i});
        }
        jdbc.batchUpdate("""
                insert into reservation_pre_order_items
                    (id, pre_order_id, menu_id, menu_name, unit_price, quantity, line_total, currency, sort_order)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
    }

    @Override
    public Optional<ReservationPreOrder> findByReservationId(UUID reservationId) {
        return Optional.ofNullable(findByReservationIds(List.of(reservationId)).get(reservationId));
    }

    @Override
    public Map<UUID, ReservationPreOrder> findByReservationIds(Collection<UUID> reservationIds) {
        List<UUID> ids = List.copyOf(reservationIds);
        Map<UUID, ReservationPreOrder> result = new LinkedHashMap<>();
        // Owner list endpoints are unbounded; chunk to stay far below PostgreSQL's bind-parameter limit.
        for (int from = 0; from < ids.size(); from += 1000) {
            result.putAll(findChunk(ids.subList(from, Math.min(ids.size(), from + 1000))));
        }
        return result;
    }

    private Map<UUID, ReservationPreOrder> findChunk(List<UUID> reservationIds) {
        List<ReservationPreOrder> preOrders = jdbc.query("""
                select id, reservation_id, restaurant_id, status, payment_mode, subtotal, currency,
                       decline_reason, decided_by, decided_at, version
                from reservation_pre_orders where reservation_id in (%s)
                """.formatted(placeholders(reservationIds.size())), this::preOrder, reservationIds.toArray());
        if (preOrders.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<ReservationPreOrder.Item>> items = new HashMap<>();
        jdbc.query("""
                select pre_order_id, menu_id, menu_name, unit_price, quantity, line_total
                from reservation_pre_order_items where pre_order_id in (%s)
                order by pre_order_id, sort_order
                """.formatted(placeholders(preOrders.size())), (ResultSet rs) -> {
                    items.computeIfAbsent(rs.getObject("pre_order_id", UUID.class), id -> new ArrayList<>())
                            .add(new ReservationPreOrder.Item(
                                    rs.getObject("menu_id", UUID.class), rs.getString("menu_name"),
                                    rs.getBigDecimal("unit_price"), rs.getInt("quantity"),
                                    rs.getBigDecimal("line_total")));
                }, preOrders.stream().map(ReservationPreOrder::id).toArray());
        Map<UUID, ReservationPreOrder> result = new LinkedHashMap<>();
        for (ReservationPreOrder preOrder : preOrders) {
            result.put(preOrder.reservationId(), withItems(preOrder, items.getOrDefault(preOrder.id(), List.of())));
        }
        return result;
    }

    @Override
    public boolean decide(ReservationPreOrder preOrder, ReservationPreOrderStatus status, String declineReason,
            UUID decidedBy, Instant decidedAt) {
        return jdbc.update("""
                update reservation_pre_orders
                set status = ?, decline_reason = ?, decided_by = ?, decided_at = ?,
                    version = version + 1, updated_at = ?
                where id = ? and version = ? and status = 'SUBMITTED'
                """, status.name(), declineReason, decidedBy, Timestamp.from(decidedAt), Timestamp.from(decidedAt),
                preOrder.id(), preOrder.version()) == 1;
    }

    @Override
    public boolean cancelOpenByReservationId(UUID reservationId, Instant now) {
        return jdbc.update("""
                update reservation_pre_orders
                set status = 'CANCELLED', version = version + 1, updated_at = ?
                where reservation_id = ? and status in ('SUBMITTED', 'ACCEPTED')
                """, Timestamp.from(now), reservationId) == 1;
    }

    private ReservationPreOrder preOrder(ResultSet rs, int row) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        return new ReservationPreOrder(
                rs.getObject("id", UUID.class),
                rs.getObject("reservation_id", UUID.class),
                rs.getObject("restaurant_id", UUID.class),
                ReservationPreOrderStatus.valueOf(rs.getString("status")),
                rs.getString("payment_mode"),
                rs.getBigDecimal("subtotal"),
                rs.getString("currency"),
                rs.getString("decline_reason"),
                rs.getObject("decided_by", UUID.class),
                decidedAt == null ? null : decidedAt.toInstant(),
                rs.getInt("version"),
                List.of());
    }

    private ReservationPreOrder withItems(ReservationPreOrder p, List<ReservationPreOrder.Item> items) {
        return new ReservationPreOrder(p.id(), p.reservationId(), p.restaurantId(), p.status(), p.paymentMode(),
                p.subtotal(), p.currency(), p.declineReason(), p.decidedBy(), p.decidedAt(), p.version(),
                List.copyOf(items));
    }

    private String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }
}
