-- Feature 04 "Menu pre-order · pay at restaurant" (Sibang Feature Concepts V4, 24 Nov 2026).
-- V1 assumptions, awaiting stakeholder confirmation:
--   1. Pre-order is optional when enabled; never mandatory.
--   2. Off by default; only System Admin enables it, and only when the restaurant has an available, non-deleted menu.
--   3. A restaurant OWNER may only edit pre_order_min_subtotal (VND) for its own restaurant.
--   4. Customers cannot edit a pre-order after booking; cancelling the reservation cancels the pre-order.
--   5. The owner accepts or declines the whole pre-order; declining it does not cancel the table booking.
--   6. Name, unit price, quantity and line total are snapshotted at creation; menu edits and reschedules keep it.
--   7. Payment is PAY_AT_RESTAURANT only; no money is collected online.
-- Version 24 skips 22/23, which are taken by the unmerged feat/vnpay-sandbox-poc and feat/nearby-map branches.

create table restaurant_service_settings (
    restaurant_id uuid primary key references restaurants (id) on delete restrict,
    pre_order_mode varchar(30) not null default 'DISABLED',
    pre_order_min_subtotal numeric(18, 2),
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    updated_by uuid references users (id) on delete set null,
    constraint restaurant_service_settings_pre_order_mode_check
        check (pre_order_mode in ('DISABLED', 'PAY_AT_RESTAURANT')),
    constraint restaurant_service_settings_min_subtotal_check
        check (pre_order_min_subtotal is null or pre_order_min_subtotal >= 0)
);

alter table reservations
    add constraint reservations_id_restaurant_unique unique (id, restaurant_id);

create table reservation_pre_orders (
    id uuid primary key,
    reservation_id uuid not null unique,
    restaurant_id uuid not null references restaurants (id) on delete restrict,
    status varchar(20) not null default 'SUBMITTED',
    payment_mode varchar(30) not null default 'PAY_AT_RESTAURANT',
    subtotal numeric(18, 2) not null,
    currency char(3) not null,
    decline_reason text,
    decided_by uuid references users (id) on delete restrict,
    decided_at timestamptz,
    version integer not null default 0,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    constraint reservation_pre_orders_reservation_fkey foreign key (reservation_id, restaurant_id)
        references reservations (id, restaurant_id) on delete restrict,
    constraint reservation_pre_orders_status_check
        check (status in ('SUBMITTED', 'ACCEPTED', 'DECLINED', 'CANCELLED')),
    constraint reservation_pre_orders_payment_mode_check check (payment_mode in ('PAY_AT_RESTAURANT')),
    constraint reservation_pre_orders_subtotal_check check (subtotal >= 0),
    constraint reservation_pre_orders_decided_check
        check (status not in ('ACCEPTED', 'DECLINED') or (decided_by is not null and decided_at is not null))
);

create index reservation_pre_orders_restaurant_status_idx on reservation_pre_orders (restaurant_id, status);

create table reservation_pre_order_items (
    id uuid primary key,
    pre_order_id uuid not null references reservation_pre_orders (id) on delete restrict,
    menu_id uuid references menus (id) on delete set null,
    menu_name varchar(100) not null,
    unit_price numeric(18, 2) not null,
    quantity integer not null,
    line_total numeric(18, 2) not null,
    currency char(3) not null,
    sort_order integer not null,
    constraint reservation_pre_order_items_unit_price_check check (unit_price >= 0),
    constraint reservation_pre_order_items_quantity_check check (quantity between 1 and 99),
    constraint reservation_pre_order_items_line_total_check check (line_total >= 0),
    constraint reservation_pre_order_items_sort_order_unique unique (pre_order_id, sort_order)
);

alter table reservation_events
    drop constraint reservation_events_event_type_check,
    add constraint reservation_events_event_type_check check (
        event_type in (
            'REQUESTED', 'CONFIRMED', 'DECLINED', 'PENDING_EXPIRED', 'REOPENED',
            'ALTERNATIVE_PROPOSED', 'ALTERNATIVE_ACCEPTED', 'ALTERNATIVE_DECLINED',
            'ANOTHER_TIME_REQUESTED', 'CANCELLED_BY_CUSTOMER', 'CANCELLED_BY_RESTAURANT',
            'RESCHEDULED', 'RESCHEDULE_DECLINED', 'CHECKED_IN', 'SEATED', 'COMPLETED', 'NO_SHOW',
            'PRE_ORDER_SUBMITTED', 'PRE_ORDER_ACCEPTED', 'PRE_ORDER_DECLINED', 'PRE_ORDER_CANCELLED'
        )
    );
