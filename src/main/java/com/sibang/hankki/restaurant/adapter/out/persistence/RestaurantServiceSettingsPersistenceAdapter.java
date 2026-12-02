package com.sibang.hankki.restaurant.adapter.out.persistence;

import com.sibang.hankki.restaurant.application.model.RestaurantServiceSettings;
import com.sibang.hankki.restaurant.application.port.out.RestaurantServiceSettingsPort;
import com.sibang.hankki.restaurant.domain.model.PreOrderMode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class RestaurantServiceSettingsPersistenceAdapter implements RestaurantServiceSettingsPort {

    private final JdbcTemplate jdbc;

    public RestaurantServiceSettingsPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<RestaurantServiceSettings> findByRestaurantId(UUID restaurantId) {
        return jdbc.query("""
                select restaurant_id, pre_order_mode, pre_order_min_subtotal
                from restaurant_service_settings where restaurant_id = ?
                """, (rs, row) -> new RestaurantServiceSettings(
                        rs.getObject("restaurant_id", UUID.class),
                        PreOrderMode.valueOf(rs.getString("pre_order_mode")),
                        rs.getBigDecimal("pre_order_min_subtotal")), restaurantId)
                .stream().findFirst();
    }

    @Override
    public RestaurantServiceSettings save(RestaurantServiceSettings settings, UUID actorUserId) {
        jdbc.update("""
                insert into restaurant_service_settings
                    (restaurant_id, pre_order_mode, pre_order_min_subtotal, updated_by)
                values (?, ?, ?, ?)
                on conflict (restaurant_id) do update set
                    pre_order_mode = excluded.pre_order_mode,
                    pre_order_min_subtotal = excluded.pre_order_min_subtotal,
                    updated_by = excluded.updated_by,
                    updated_at = current_timestamp
                """, settings.restaurantId(), settings.preOrderMode().name(), settings.preOrderMinSubtotal(),
                actorUserId);
        return settings;
    }

    @Override
    public boolean hasAvailableMenu(UUID restaurantId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from menus
                               where restaurant_id = ? and is_available = true and deleted_at is null)
                """, Boolean.class, restaurantId));
    }
}
