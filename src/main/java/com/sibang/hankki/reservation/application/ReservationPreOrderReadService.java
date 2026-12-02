package com.sibang.hankki.reservation.application;

import com.sibang.hankki.reservation.application.port.in.ReservationPreOrderUseCase;
import com.sibang.hankki.reservation.application.port.out.ReservationPreOrderPersistencePort;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationPreOrderReadService implements ReservationPreOrderUseCase {

    private final ReservationPreOrderPersistencePort port;

    public ReservationPreOrderReadService(ReservationPreOrderPersistencePort port) {
        this.port = port;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PreOrderView> find(UUID reservationId) {
        return port.findByReservationId(reservationId).map(PreOrderView::from);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PreOrderView> findAll(Collection<UUID> reservationIds) {
        Map<UUID, PreOrderView> views = new LinkedHashMap<>();
        port.findByReservationIds(reservationIds).forEach((id, preOrder) -> views.put(id, PreOrderView.from(preOrder)));
        return views;
    }
}
