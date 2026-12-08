-- Feature 01 "On-site waitlist" (Sibang Feature Concepts V4, 24 Nov 2026, p.01-02, settings p.14).
-- A walk-in queue at the restaurant (take a number, staff call you); not a waitlist for full reservation slots.
-- V1 assumptions, awaiting stakeholder confirmation:
--   1. Off by default. Only System Admin enables it, and only when the restaurant is ACTIVE (approved)
--      and has business hours.
--   2. Notifications are in-app only (the customer polls their entry). No SMS or push provider.
--   3. Numbers restart every service day. service_date is today in restaurants.timezone.
--      queue_number = prefix || '-' || 3-digit zero-padded sequence, e.g. A-018. Default prefix 'A'.
--   4. A ticket can be called at most waitlist_max_calls times (default 3); one more call is rejected and
--      staff mark it NO_SHOW. No automatic job in V1.
--   5. One active ticket (WAITING or CALLED) per phone and per customer_id, per restaurant per service day.
--   6. Party size 1..20.
--   7. The venue tablet is logged in with an OWNER or STAFF account of that restaurant.
-- V22/V23 stay an intentional gap (VNPay on hold, nearby-map dropped).

alter table restaurant_service_settings
    add column waitlist_enabled boolean not null default false,
    add column waitlist_queue_prefix varchar(4) not null default 'A',
    add column waitlist_max_calls smallint not null default 3,
    add constraint restaurant_service_settings_waitlist_prefix_check
        check (waitlist_queue_prefix ~ '^[A-Z]{1,4}$'),
    add constraint restaurant_service_settings_waitlist_max_calls_check
        check (waitlist_max_calls between 1 and 10);

create table waitlist_entries (
    id uuid primary key,
    restaurant_id uuid not null references restaurants (id) on delete restrict,
    service_date date not null,
    sequence integer not null,
    queue_number varchar(16) not null,
    party_size integer not null,
    registration_method varchar(20) not null,
    customer_id uuid references users (id) on delete restrict,
    customer_phone varchar(30),
    status varchar(20) not null default 'WAITING',
    call_count smallint not null default 0,
    called_at timestamptz,
    seated_at timestamptz,
    closed_at timestamptz,
    cancel_reason text,
    idempotency_key varchar(255) not null unique,
    request_fingerprint varchar(64) not null,
    version integer not null default 0,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    constraint waitlist_entries_sequence_unique unique (restaurant_id, service_date, sequence),
    constraint waitlist_entries_sequence_check check (sequence > 0),
    constraint waitlist_entries_party_size_check check (party_size between 1 and 20),
    constraint waitlist_entries_method_check check (registration_method in ('PHONE', 'MEMBER_QR')),
    constraint waitlist_entries_status_check
        check (status in ('WAITING', 'CALLED', 'SEATED', 'CANCELLED', 'NO_SHOW')),
    constraint waitlist_entries_call_count_check check (call_count >= 0),
    constraint waitlist_entries_identity_check check (
        (registration_method = 'PHONE' and customer_phone is not null)
        or (registration_method = 'MEMBER_QR' and customer_id is not null))
);

create unique index waitlist_entries_active_phone_unique
    on waitlist_entries (restaurant_id, service_date, customer_phone)
    where status in ('WAITING', 'CALLED') and customer_phone is not null;

create unique index waitlist_entries_active_customer_unique
    on waitlist_entries (restaurant_id, service_date, customer_id)
    where status in ('WAITING', 'CALLED') and customer_id is not null;

create index waitlist_entries_restaurant_day_status_idx
    on waitlist_entries (restaurant_id, service_date, status);

create index waitlist_entries_customer_idx on waitlist_entries (customer_id) where customer_id is not null;

create table waitlist_events (
    id uuid primary key,
    entry_id uuid not null references waitlist_entries (id) on delete restrict,
    event_type varchar(20) not null,
    actor_user_id uuid references users (id) on delete restrict,
    metadata jsonb,
    created_at timestamptz not null default current_timestamp,
    constraint waitlist_events_event_type_check
        check (event_type in ('REGISTERED', 'CALLED', 'SEATED', 'CANCELLED', 'NO_SHOW', 'NOTIFIED'))
);

create index waitlist_events_entry_created_at_idx on waitlist_events (entry_id, created_at);
